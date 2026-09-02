package com.example.cinema.service;

import java.time.Instant;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.OrderSideEffectOutboxDao;
import com.example.cinema.model.OrderSideEffectType;

@Service
public class OrderSideEffectOutboxService {

    private final OrderSideEffectOutboxDao outboxDao;
    private final ApplicationEventPublisher eventPublisher;

    public OrderSideEffectOutboxService(
            OrderSideEffectOutboxDao outboxDao,
            ApplicationEventPublisher eventPublisher) {
        this.outboxDao = outboxDao;
        this.eventPublisher = eventPublisher;
    }

    public void enqueueOrderCreated(long memberId, long orderId, int totalPrice) {
        enqueue("ORDER_CREATED:" + orderId, OrderSideEffectType.ORDER_CREATED,
                memberId, orderId, totalPrice, null, AppClock.nowInstant());
    }

    public void enqueuePaymentSucceeded(
            long memberId,
            long orderId,
            int totalPrice,
            String reference,
            Instant paidAt) {
        enqueue("PAYMENT_SUCCEEDED:" + orderId, OrderSideEffectType.PAYMENT_SUCCEEDED,
                memberId, orderId, totalPrice, reference, paidAt);
    }

    public void enqueuePaymentFailed(
            long transactionId,
            long memberId,
            long orderId,
            String reason) {
        enqueue("PAYMENT_FAILED:" + transactionId, OrderSideEffectType.PAYMENT_FAILED,
                memberId, orderId, 0, reason, AppClock.nowInstant());
    }

    public void enqueueOrderExpired(long memberId, long orderId, int timeoutMinutes) {
        enqueue("ORDER_EXPIRED:" + orderId, OrderSideEffectType.ORDER_EXPIRED,
                memberId, orderId, timeoutMinutes, null, AppClock.nowInstant());
    }

    public void enqueueOrderCancelled(long memberId, long orderId, int totalPrice, Instant cancelledAt) {
        enqueue("ORDER_CANCELLED:" + orderId, OrderSideEffectType.ORDER_CANCELLED,
                memberId, orderId, totalPrice, null, cancelledAt);
    }

    private void enqueue(
            String eventKey,
            OrderSideEffectType eventType,
            long memberId,
            long orderId,
            int amount,
            String detail,
            Instant happenedAt) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("訂單副作用事件必須與核心狀態在同一交易寫入");
        }
        Instant eventTime = happenedAt == null ? AppClock.nowInstant() : happenedAt;
        long outboxId = outboxDao.insertIfAbsent(
                eventKey,
                eventType,
                memberId,
                orderId,
                amount,
                detail,
                eventTime);
        eventPublisher.publishEvent(new QueuedEvent(outboxId));
    }

    public record QueuedEvent(long outboxId) {
    }
}
