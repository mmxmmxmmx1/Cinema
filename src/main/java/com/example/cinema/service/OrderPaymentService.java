package com.example.cinema.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.PaymentAttemptDao;
import com.example.cinema.dao.PaymentAttemptDao.IdempotencyState;
import com.example.cinema.dao.UserDao;
import com.example.cinema.dto.OrderDetailResponse;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.MemberOrderRecord;
import com.example.cinema.model.OrderStatus;
import com.example.cinema.model.ShowtimeDetails;
import com.example.cinema.model.User;

@Service
public class OrderPaymentService {

    private static final Logger log = LoggerFactory.getLogger(OrderPaymentService.class);
    private static final int PAYMENT_CLAIM_STALE_MINUTES = 2;
    private static final String UNKNOWN_PAYMENT_MESSAGE =
            "付款結果尚待確認，為避免重複扣款，請勿再次付款並聯絡客服。";

    private final PaymentAttemptDao paymentAttemptDao;
    private final PaymentGateway paymentGateway;
    private final UserDao userDao;
    private final MemberOrderDao orderDao;
    private final MovieService movieService;
    private final OrderPolicy orderPolicy;
    private final OrderReservationService reservationService;
    private final MemberOrderQueryService queryService;
    private final OrderSideEffectOutboxService sideEffectOutboxService;
    private final AuditLogService auditLogService;
    private final TransactionTemplate phaseTransaction;
    private final TransactionTemplate gatewayTransaction;
    private volatile Boolean paymentIdempotencyEnabled;

    public OrderPaymentService(
            PaymentAttemptDao paymentAttemptDao,
            PaymentGateway paymentGateway,
            UserDao userDao,
            MemberOrderDao orderDao,
            MovieService movieService,
            OrderPolicy orderPolicy,
            OrderReservationService reservationService,
            MemberOrderQueryService queryService,
            OrderSideEffectOutboxService sideEffectOutboxService,
            AuditLogService auditLogService,
            PlatformTransactionManager transactionManager) {
        this.paymentAttemptDao = paymentAttemptDao;
        this.paymentGateway = paymentGateway;
        this.userDao = userDao;
        this.orderDao = orderDao;
        this.movieService = movieService;
        this.orderPolicy = orderPolicy;
        this.reservationService = reservationService;
        this.queryService = queryService;
        this.sideEffectOutboxService = sideEffectOutboxService;
        this.auditLogService = auditLogService;

        this.phaseTransaction = new TransactionTemplate(transactionManager);
        this.phaseTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.phaseTransaction.setTimeout(10);

        this.gatewayTransaction = new TransactionTemplate(transactionManager);
        this.gatewayTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    public OrderDetailResponse payOrder(
            String memberUsername,
            long orderId,
            PaymentMode mode,
            String idempotencyKey) {
        String safeIdempotencyKey = normalizeIdempotencyKey(idempotencyKey);
        PaymentMode effectiveMode = mode == null ? PaymentMode.SUCCESS : mode;
        PaymentPreparation preparation = phaseTransaction.execute(status -> preparePayment(
                memberUsername,
                orderId,
                effectiveMode,
                safeIdempotencyKey));
        if (preparation == null) {
            throw new TicketPurchaseRuleViolationException("無法建立付款請求，請稍後再試。");
        }
        if (preparation.rejection() != null) {
            throw new TicketPurchaseRuleViolationException(preparation.rejection());
        }
        if (preparation.completed()) {
            return queryService.getOrderDetail(preparation.memberId(), preparation.orderId());
        }

        PaymentGatewayResult gatewayResult;
        try {
            gatewayResult = gatewayTransaction.execute(status -> paymentGateway.charge(
                    new PaymentGatewayRequest(
                            preparation.orderId(),
                            preparation.memberId(),
                            preparation.amount(),
                            preparation.mode())));
            if (gatewayResult == null || gatewayResult.outcome() == null) {
                throw new IllegalStateException("付款閘道未回傳有效結果");
            }
        } catch (RuntimeException ex) {
            recordUnknownResult(preparation, ex);
            throw new TicketPurchaseRuleViolationException(UNKNOWN_PAYMENT_MESSAGE);
        }

        try {
            phaseTransaction.executeWithoutResult(status -> completePayment(preparation, gatewayResult));
        } catch (RuntimeException ex) {
            recordUnknownResult(preparation, ex);
            if (ex instanceof TicketPurchaseRuleViolationException ruleViolation) {
                throw ruleViolation;
            }
            throw new TicketPurchaseRuleViolationException(UNKNOWN_PAYMENT_MESSAGE);
        }
        return loadCompletedPaymentDetail(preparation);
    }

    String normalizeIdempotencyKey(String key) {
        if (key == null) {
            return "";
        }
        String safe = key.trim();
        if (safe.isEmpty()) {
            return "";
        }
        return safe.length() > 120 ? safe.substring(0, 120) : safe;
    }

    private OrderDetailResponse loadCompletedPaymentDetail(PaymentPreparation preparation) {
        try {
            return queryService.getOrderDetail(preparation.memberId(), preparation.orderId());
        } catch (DataAccessException ex) {
            throw new ServiceUnavailableException(
                    "付款結果已寫入，但訂單明細暫時無法讀取，請稍後重新整理訂單。",
                    ex);
        }
    }

    void assertCancellationAllowed(long orderId) {
        String blocked = paymentBlockMessage(paymentAttemptDao.findBlockingStatusesForUpdate(orderId),
                "付款請求處理中，完成前無法取消訂單。");
        if (blocked != null) {
            throw new TicketPurchaseRuleViolationException(blocked);
        }
    }

    private PaymentPreparation preparePayment(
            String memberUsername,
            long orderId,
            PaymentMode mode,
            String idempotencyKey) {
        User member = loadAndLockMember(memberUsername);
        MemberOrderRecord order = requireOrderForUpdate(orderId);

        if (order.memberId() != member.getId()) {
            throw new TicketPurchaseRuleViolationException("無權限操作此訂單。");
        }
        if (order.status() == OrderStatus.PAID) {
            if (!idempotencyKey.isBlank()
                    && hasSucceededIdempotency(member.getId(), orderId, idempotencyKey)) {
                return PaymentPreparation.completed(member.getId(), orderId);
            }
            throw new TicketPurchaseRuleViolationException("此訂單已付款。");
        }
        if (order.status() == OrderStatus.CANCELLED) {
            throw new TicketPurchaseRuleViolationException("此訂單已取消，無法付款。");
        }
        if (order.status() == OrderStatus.EXPIRED) {
            throw new TicketPurchaseRuleViolationException("此訂單已逾時失效，請重新下單。");
        }

        List<String> blockingStatuses = paymentAttemptDao.findBlockingStatusesForUpdate(orderId);
        if (blockingStatuses.contains("PROCESSING")) {
            Instant now = AppClock.nowInstant();
            if (paymentAttemptDao.markStaleProcessingUnknownForOrder(orderId, staleBefore(now), now) > 0) {
                return PaymentPreparation.rejected(UNKNOWN_PAYMENT_MESSAGE);
            }
        }
        String blocked = paymentBlockMessage(blockingStatuses, "付款請求處理中，請稍候再刷新。");
        if (blocked != null) {
            return PaymentPreparation.rejected(blocked);
        }

        if (orderPolicy.isPastPendingTimeout(order.createdAt())) {
            expireBeforePayment(order);
            return PaymentPreparation.completed(member.getId(), orderId);
        }
        if (!movieService.isBookingWindowOpenNow()) {
            throw new TicketPurchaseRuleViolationException("目前非訂票時段（每日 07:00 - 22:45）。");
        }
        if (!movieService.isShowtimeOpenForPurchase(order.movieId(), order.showtimeId())) {
            throw new TicketPurchaseRuleViolationException("此場次已開演或已結束，請重新選擇場次。");
        }

        IdempotencyStartResult startResult = beginIdempotency(member.getId(), orderId, idempotencyKey);
        if (startResult == IdempotencyStartResult.SUCCEEDED) {
            throw new TicketPurchaseRuleViolationException("付款紀錄已成功，訂單狀態確認中，請勿重複付款。");
        }
        if (startResult == IdempotencyStartResult.IN_PROGRESS) {
            throw new TicketPurchaseRuleViolationException("付款請求處理中，請稍候再刷新。");
        }

        List<String> seatIds = orderDao.findSeatIds(orderId);
        validateOrderSeats(seatIds);
        ShowtimeDetails details = movieService.getShowtimeDetails(order.movieId(), order.showtimeId());
        if (!order.auditorium().equals(details.getShowtime().getAuditorium())) {
            throw new TicketPurchaseRuleViolationException("訂單影廳資訊不一致，請重新下單。");
        }

        reservationService.enforcePerScreeningTicketCap(
                member.getId(),
                order.movieId(),
                order.showtimeId(),
                seatIds.size(),
                orderId);
        Instant showStartAt = movieService.resolveShowStartInstant(order.movieId(), order.showtimeId());
        reservationService.reserveScreeningQuota(
                orderId,
                member.getId(),
                order.movieId(),
                order.showtimeId(),
                showStartAt,
                seatIds.size());
        ensureExpectedSeatHolds(order, details, seatIds, showStartAt);

        long transactionId = paymentAttemptDao.insertTransaction(
                orderId,
                member.getId(),
                order.totalPrice(),
                mode.name(),
                AppClock.nowInstant());
        if (transactionId <= 0) {
            throw new TicketPurchaseRuleViolationException("無法建立付款交易，請稍後再試。");
        }
        return PaymentPreparation.pending(
                transactionId,
                orderId,
                member.getId(),
                order.totalPrice(),
                mode,
                idempotencyKey);
    }

    private void completePayment(
            PaymentPreparation preparation,
            PaymentGatewayResult gatewayResult) {
        MemberOrderRecord order = requireOrderForUpdate(preparation.orderId());
        if (order.memberId() != preparation.memberId()) {
            throw new TicketPurchaseRuleViolationException("付款訂單歸屬異常，請聯絡客服。");
        }

        if (order.status() == OrderStatus.CANCELLED || order.status() == OrderStatus.EXPIRED) {
            String transactionStatus = gatewayResult.outcome() == PaymentOutcome.SUCCESS
                    ? "REQUIRES_REFUND"
                    : gatewayStatus(gatewayResult.outcome());
            completeAttempt(preparation, transactionStatus, gatewayResult);
            finishIdempotency(
                    preparation.memberId(),
                    preparation.orderId(),
                    preparation.idempotencyKey(),
                    gatewayResult.outcome() == PaymentOutcome.SUCCESS ? "UNKNOWN" : "FAILED");
            auditLogService.log(
                    "MEMBER",
                    String.valueOf(preparation.memberId()),
                    "ORDER_PAY",
                    "ORDER",
                    String.valueOf(preparation.orderId()),
                    "FAILED",
                    "gatewayResult=" + gatewayResult.outcome() + ",orderStatus=" + order.status());
            return;
        }

        if (gatewayResult.outcome() != PaymentOutcome.SUCCESS) {
            recordPaymentFailure(order, preparation, gatewayResult);
            return;
        }

        if (!order.status().canTransitionTo(OrderStatus.PAID)) {
            throw new TicketPurchaseRuleViolationException("此訂單狀態無法轉為已付款。");
        }
        Instant paidAt = AppClock.nowInstant();
        int updated = orderDao.markPaid(
                preparation.orderId(),
                gatewayResult.reference(),
                preparation.mode().name(),
                paidAt);
        if (updated != 1) {
            throw new TicketPurchaseRuleViolationException("訂單狀態已變更，付款結果無法寫入，請重新查詢訂單。");
        }
        completeAttempt(preparation, "SUCCESS", gatewayResult);
        finishIdempotency(
                preparation.memberId(),
                preparation.orderId(),
                preparation.idempotencyKey(),
                "SUCCEEDED");
        sideEffectOutboxService.enqueuePaymentSucceeded(
                preparation.memberId(),
                preparation.orderId(),
                order.totalPrice(),
                gatewayResult.reference(),
                paidAt);
        auditLogService.log(
                "MEMBER",
                String.valueOf(preparation.memberId()),
                "ORDER_PAY",
                "ORDER",
                String.valueOf(preparation.orderId()),
                "SUCCESS",
                "mode=" + preparation.mode() + ",amount=" + order.totalPrice());
    }

    private void recordPaymentFailure(
            MemberOrderRecord order,
            PaymentPreparation preparation,
            PaymentGatewayResult gatewayResult) {
        String reason = gatewayResult.outcome() == PaymentOutcome.TIMEOUT
                ? "PAYMENT_TIMEOUT"
                : "PAYMENT_FAILED";
        Instant failedAt = AppClock.nowInstant();
        int updated = orderDao.markFailed(
                order.id(),
                preparation.mode().name(),
                gatewayResult.reference(),
                reason,
                failedAt);
        if (updated != 1) {
            throw new TicketPurchaseRuleViolationException("訂單狀態已變更，付款失敗結果無法寫入。");
        }
        completeAttempt(preparation, gatewayStatus(gatewayResult.outcome()), gatewayResult);
        finishIdempotency(
                order.memberId(),
                order.id(),
                preparation.idempotencyKey(),
                "FAILED");
        sideEffectOutboxService.enqueuePaymentFailed(
                preparation.transactionId(),
                order.memberId(),
                order.id(),
                gatewayResult.message());
        auditLogService.log(
                "MEMBER",
                String.valueOf(order.memberId()),
                "ORDER_PAY",
                "ORDER",
                String.valueOf(order.id()),
                "FAILED",
                "mode=" + preparation.mode() + ",reason=" + reason);
    }

    private void completeAttempt(
            PaymentPreparation preparation,
            String status,
            PaymentGatewayResult gatewayResult) {
        Instant completedAt = AppClock.nowInstant();
        int updated = paymentAttemptDao.completeTransaction(
                preparation.transactionId(),
                status,
                gatewayResult.reference(),
                gatewayResult.message(),
                completedAt);
        if (updated != 1) {
            throw new IllegalStateException("付款交易狀態已被其他程序更新");
        }
    }

    private void recordUnknownResult(PaymentPreparation preparation, RuntimeException cause) {
        try {
            Instant completedAt = AppClock.nowInstant();
            phaseTransaction.executeWithoutResult(status -> {
                paymentAttemptDao.completeTransaction(
                        preparation.transactionId(),
                        "UNKNOWN",
                        null,
                        safeErrorMessage(cause),
                        completedAt);
                finishIdempotency(
                        preparation.memberId(),
                        preparation.orderId(),
                        preparation.idempotencyKey(),
                        "UNKNOWN");
                auditLogService.log(
                        "MEMBER",
                        String.valueOf(preparation.memberId()),
                        "ORDER_PAY",
                        "ORDER",
                        String.valueOf(preparation.orderId()),
                        "FAILED",
                        "gateway-result-unknown");
            });
        } catch (RuntimeException ignored) {
            // The PROCESSING row remains a fail-closed claim and will be changed to UNKNOWN when it becomes stale.
        }
    }

    @Scheduled(
            fixedDelayString = "${app.order.expire-check-ms:60000}",
            initialDelayString = "${app.order.expire-check-ms:60000}")
    public void recoverStalePaymentAttempts() {
        try {
            Instant now = AppClock.nowInstant();
            phaseTransaction.executeWithoutResult(status -> paymentAttemptDao.markStaleProcessingUnknown(staleBefore(now), now));
        } catch (RuntimeException ex) {
            log.warn("Skip stale payment recovery: {}", ex.getClass().getSimpleName());
        }
    }

    private static String paymentBlockMessage(List<String> statuses, String processingMessage) {
        if (statuses.contains("UNKNOWN") || statuses.contains("REQUIRES_REFUND")) {
            return UNKNOWN_PAYMENT_MESSAGE;
        }
        return statuses.contains("PROCESSING") ? processingMessage : null;
    }

    private static Instant staleBefore(Instant now) {
        return now.minus(PAYMENT_CLAIM_STALE_MINUTES, ChronoUnit.MINUTES);
    }

    private void ensureExpectedSeatHolds(
            MemberOrderRecord order,
            ShowtimeDetails details,
            List<String> seatIds,
            Instant showStartAt) {
        Set<String> heldSeats = reservationService.findHeldSeats(order.id());
        Set<String> expectedSeats = new LinkedHashSet<>(seatIds);
        if (heldSeats.isEmpty()) {
            reservationService.assertSeatsAvailable(details, seatIds);
            reservationService.reserveSeatsForOrder(
                    order.id(),
                    order.memberId(),
                    order.movieId(),
                    order.showtimeId(),
                    order.auditorium(),
                    expectedSeats,
                    showStartAt.atZone(AppClock.zoneId()).toLocalDate(),
                    showStartAt);
        } else if (!heldSeats.equals(expectedSeats)) {
            throw new TicketPurchaseRuleViolationException("訂單座位鎖定資料異常，請取消後重新下單。");
        }
    }

    private void expireBeforePayment(MemberOrderRecord order) {
        Instant expiredAt = AppClock.nowInstant();
        int updated = orderDao.markExpired(order.id(), "PAYMENT_TIMEOUT", expiredAt);
        if (updated != 1) {
            throw new TicketPurchaseRuleViolationException("訂單狀態已變更，請重新查詢後再試。");
        }
        reservationService.releaseSeats(order.id());
        reservationService.releaseQuota(order.id());
        sideEffectOutboxService.enqueueOrderExpired(
                order.memberId(),
                order.id(),
                orderPolicy.pendingTimeoutMinutes());
        auditLogService.log(
                "MEMBER",
                String.valueOf(order.memberId()),
                "ORDER_PAY",
                "ORDER",
                String.valueOf(order.id()),
                "FAILED",
                "timeout-before-payment");
    }

    private IdempotencyStartResult beginIdempotency(long memberId, long orderId, String key) {
        if (key == null || key.isBlank() || !isIdempotencyEnabled()) {
            return IdempotencyStartResult.NEW;
        }
        try {
            IdempotencyState existing = paymentAttemptDao.findIdempotency(memberId, orderId, key);
            if (existing != null) {
                if ("SUCCEEDED".equalsIgnoreCase(existing.status())) {
                    return IdempotencyStartResult.SUCCEEDED;
                }
                Instant staleBefore = AppClock.nowInstant().minus(PAYMENT_CLAIM_STALE_MINUTES, ChronoUnit.MINUTES);
                if ("IN_PROGRESS".equalsIgnoreCase(existing.status())
                        && existing.updatedAt() != null
                        && existing.updatedAt().isAfter(staleBefore)) {
                    return IdempotencyStartResult.IN_PROGRESS;
                }
                paymentAttemptDao.markIdempotency(memberId, orderId, key, "IN_PROGRESS", AppClock.nowInstant());
                return IdempotencyStartResult.NEW;
            }
            paymentAttemptDao.insertIdempotency(memberId, orderId, key);
            return IdempotencyStartResult.NEW;
        } catch (DataAccessException ex) {
            try {
                IdempotencyState reloaded = paymentAttemptDao.findIdempotency(memberId, orderId, key);
                if (reloaded != null && "SUCCEEDED".equalsIgnoreCase(reloaded.status())) {
                    return IdempotencyStartResult.SUCCEEDED;
                }
                if (reloaded != null && "IN_PROGRESS".equalsIgnoreCase(reloaded.status())) {
                    return IdempotencyStartResult.IN_PROGRESS;
                }
            } catch (DataAccessException ignored) {
                paymentIdempotencyEnabled = Boolean.FALSE;
            }
            return IdempotencyStartResult.NEW;
        }
    }

    private void finishIdempotency(long memberId, long orderId, String key, String status) {
        if (key == null || key.isBlank() || !isIdempotencyEnabled()) {
            return;
        }
        try {
            paymentAttemptDao.markIdempotency(memberId, orderId, key, status, AppClock.nowInstant());
        } catch (DataAccessException ex) {
            paymentIdempotencyEnabled = Boolean.FALSE;
        }
    }

    private boolean hasSucceededIdempotency(long memberId, long orderId, String key) {
        if (key == null || key.isBlank() || !isIdempotencyEnabled()) {
            return false;
        }
        try {
            return paymentAttemptDao.hasSucceededIdempotency(memberId, orderId, key);
        } catch (DataAccessException ex) {
            paymentIdempotencyEnabled = Boolean.FALSE;
            return false;
        }
    }

    private boolean isIdempotencyEnabled() {
        Boolean cached = paymentIdempotencyEnabled;
        if (Boolean.TRUE.equals(cached)) {
            return true;
        }
        try {
            paymentAttemptDao.probeIdempotencyTable();
            paymentIdempotencyEnabled = Boolean.TRUE;
        } catch (DataAccessException ex) {
            paymentIdempotencyEnabled = Boolean.FALSE;
        }
        return paymentIdempotencyEnabled.booleanValue();
    }

    private MemberOrderRecord requireOrderForUpdate(long orderId) {
        return orderDao.findByIdForUpdate(orderId)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到訂單。"));
    }

    private User loadAndLockMember(String username) {
        User member = userDao.findMemberByUsername(username)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到會員帳號。"));
        if (!userDao.lockMemberById(member.getId())) {
            throw new TicketPurchaseRuleViolationException("找不到會員帳號。");
        }
        return member;
    }

    private static void validateOrderSeats(List<String> seatIds) {
        if (seatIds.isEmpty()) {
            throw new TicketPurchaseRuleViolationException("訂單沒有任何座位，無法付款。");
        }
        if (seatIds.size() > OrderPolicy.MAX_TICKETS_PER_ORDER) {
            throw new TicketPurchaseRuleViolationException("訂單座位數超過 4，無法付款。");
        }
    }

    private static String gatewayStatus(PaymentOutcome outcome) {
        return switch (outcome) {
            case SUCCESS -> "SUCCESS";
            case FAILED -> "FAILED";
            case TIMEOUT -> "TIMEOUT";
        };
    }

    private static String safeErrorMessage(RuntimeException cause) {
        String message = cause == null ? null : cause.getMessage();
        if (message == null || message.isBlank()) {
            return "gateway-result-unknown";
        }
        String safe = cause.getClass().getSimpleName() + ": " + message.trim();
        return safe.length() > 255 ? safe.substring(0, 255) : safe;
    }

    private record PaymentPreparation(
            long transactionId,
            long orderId,
            long memberId,
            int amount,
            PaymentMode mode,
            String idempotencyKey,
            boolean completed,
            String rejection) {

        private static PaymentPreparation pending(
                long transactionId,
                long orderId,
                long memberId,
                int amount,
                PaymentMode mode,
                String idempotencyKey) {
            return new PaymentPreparation(
                    transactionId,
                    orderId,
                    memberId,
                    amount,
                    mode,
                    idempotencyKey,
                    false,
                    null);
        }

        private static PaymentPreparation completed(long memberId, long orderId) {
            return new PaymentPreparation(0, orderId, memberId, 0, PaymentMode.SUCCESS, "", true, null);
        }

        private static PaymentPreparation rejected(String reason) {
            return new PaymentPreparation(0, 0, 0, 0, null, "", false, reason);
        }
    }

    private enum IdempotencyStartResult {
        NEW,
        IN_PROGRESS,
        SUCCEEDED
    }
}
