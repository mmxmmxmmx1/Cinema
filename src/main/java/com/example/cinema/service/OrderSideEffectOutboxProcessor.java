package com.example.cinema.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.OrderSideEffectOutboxDao;
import com.example.cinema.model.OrderSideEffectEvent;
import com.example.cinema.model.OrderStatus;

@Service
public class OrderSideEffectOutboxProcessor {

    private static final Logger log = LoggerFactory.getLogger(OrderSideEffectOutboxProcessor.class);

    private final OrderSideEffectOutboxDao outboxDao;
    private final MemberOrderDao orderDao;
    private final MemberNotificationService notificationService;
    private final MemberLoyaltyService loyaltyService;
    private final TransactionTemplate processingTransaction;
    private final TransactionTemplate failureTransaction;
    private final int batchSize;
    private final int retentionDays;

    public OrderSideEffectOutboxProcessor(
            OrderSideEffectOutboxDao outboxDao,
            MemberOrderDao orderDao,
            MemberNotificationService notificationService,
            MemberLoyaltyService loyaltyService,
            PlatformTransactionManager transactionManager,
            @Value("${app.order-side-effect.batch-size:100}") int batchSize,
            @Value("${app.order-side-effect.retention-days:30}") int retentionDays) {
        this.outboxDao = outboxDao;
        this.orderDao = orderDao;
        this.notificationService = notificationService;
        this.loyaltyService = loyaltyService;
        this.batchSize = Math.max(1, Math.min(500, batchSize));
        this.retentionDays = Math.max(1, retentionDays);

        this.processingTransaction = requiresNew(transactionManager);
        this.failureTransaction = requiresNew(transactionManager);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void processAfterCommit(OrderSideEffectOutboxService.QueuedEvent event) {
        processNow(event.outboxId());
    }

    @Scheduled(fixedDelayString = "${app.order-side-effect.process-ms:5000}")
    public void processPending() {
        List<Long> dueIds;
        try {
            dueIds = outboxDao.findDueIds(AppClock.nowInstant(), batchSize);
        } catch (DataAccessException ex) {
            log.debug("Skip order side-effect sweep: {}", ex.getMessage());
            return;
        }
        for (Long id : dueIds) {
            if (id != null) {
                processNow(id.longValue());
            }
        }
    }

    public boolean processNow(long outboxId) {
        try {
            Boolean processed = processingTransaction.execute(status -> processLocked(outboxId));
            return Boolean.TRUE.equals(processed);
        } catch (RuntimeException ex) {
            recordFailure(outboxId, ex);
            log.warn("Order side-effect event {} failed and remains pending: {}", outboxId, safeMessage(ex));
            return false;
        }
    }

    @Scheduled(fixedDelayString = "${app.order-side-effect.cleanup-ms:3600000}")
    public void purgeProcessed() {
        try {
            Instant cutoff = AppClock.nowInstant().minus(retentionDays, ChronoUnit.DAYS);
            int deleted = outboxDao.deleteProcessedBefore(cutoff);
            if (deleted > 0) {
                log.info("Purged {} processed order side-effect event(s).", deleted);
            }
        } catch (DataAccessException ex) {
            log.debug("Skip order side-effect cleanup: {}", ex.getMessage());
        }
    }

    private boolean processLocked(long outboxId) {
        var event = outboxDao.findPendingByIdForUpdate(outboxId);
        if (event.isEmpty()) {
            return false;
        }
        dispatch(event.get());
        if (outboxDao.markProcessed(outboxId, AppClock.nowInstant()) != 1) {
            throw new IllegalStateException("訂單副作用事件狀態已被其他程序更新");
        }
        return true;
    }

    private void dispatch(OrderSideEffectEvent event) {
        switch (event.eventType()) {
            case ORDER_CREATED -> notificationService.notifyOrderCreated(
                    event.memberId(), event.orderId(), event.amount(), event.eventKey());
            case PAYMENT_SUCCEEDED -> {
                loyaltyService.awardPaidOrder(
                        event.memberId(), event.orderId(), event.amount(), event.happenedAt());
                if (isAlreadyCancelled(event)) {
                    loyaltyService.rollbackPaidOrder(
                            event.memberId(), event.orderId(), event.amount(), AppClock.nowInstant());
                }
                notificationService.notifyPaymentSuccess(
                        event.memberId(), event.orderId(), event.detail(), event.eventKey());
            }
            case PAYMENT_FAILED -> notificationService.notifyPaymentFailed(
                    event.memberId(), event.orderId(), event.detail(), event.eventKey());
            case ORDER_EXPIRED -> notificationService.notifyOrderExpired(
                    event.memberId(), event.orderId(), event.amount(), event.eventKey());
            case ORDER_CANCELLED -> {
                loyaltyService.rollbackPaidOrder(
                        event.memberId(), event.orderId(), event.amount(), event.happenedAt());
                notificationService.notifyOrderCancelled(event.memberId(), event.orderId(), event.eventKey());
            }
        }
    }

    private boolean isAlreadyCancelled(OrderSideEffectEvent event) {
        return orderDao.findById(event.orderId())
                .map(order -> order.status() == OrderStatus.CANCELLED)
                .orElse(false);
    }

    private void recordFailure(long outboxId, RuntimeException ex) {
        try {
            failureTransaction.executeWithoutResult(status -> outboxDao.markFailedAttempt(
                    outboxId,
                    ex.getClass().getSimpleName() + ": " + safeMessage(ex),
                    AppClock.nowInstant()));
        } catch (RuntimeException recordFailure) {
            log.error("Could not record failure for order side-effect event {}: {}",
                    outboxId, safeMessage(recordFailure));
        }
    }

    private static TransactionTemplate requiresNew(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setTimeout(10);
        return template;
    }

    private static String safeMessage(RuntimeException ex) {
        if (ex == null || ex.getMessage() == null || ex.getMessage().isBlank()) {
            return "unknown-side-effect-error";
        }
        String message = ex.getMessage().trim();
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
