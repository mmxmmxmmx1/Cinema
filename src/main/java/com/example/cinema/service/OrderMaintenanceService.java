package com.example.cinema.service;

import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.model.MemberOrderRecord;

@Service
public class OrderMaintenanceService {

    private static final Logger log = LoggerFactory.getLogger(OrderMaintenanceService.class);
    private static final int EXPIRATION_BATCH_SIZE = 100;

    private final MemberOrderDao orderDao;
    private final OrderReservationDao reservationDao;
    private final OrderReservationService reservationService;
    private final OrderScreeningResolver screeningResolver;
    private final OrderPolicy orderPolicy;
    private final OrderSideEffectOutboxService sideEffectOutboxService;
    private final AuditLogService auditLogService;

    public OrderMaintenanceService(
            MemberOrderDao orderDao,
            OrderReservationDao reservationDao,
            OrderReservationService reservationService,
            OrderScreeningResolver screeningResolver,
            OrderPolicy orderPolicy,
            OrderSideEffectOutboxService sideEffectOutboxService,
            AuditLogService auditLogService) {
        this.orderDao = orderDao;
        this.reservationDao = reservationDao;
        this.reservationService = reservationService;
        this.screeningResolver = screeningResolver;
        this.orderPolicy = orderPolicy;
        this.sideEffectOutboxService = sideEffectOutboxService;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public void expireTimedOutPendingOrders() {
        expireTimedOutPendingOrdersAndCount();
    }

    @Transactional
    public int expireTimedOutPendingOrdersAndCount() {
        List<MemberOrderRecord> orders;
        try {
            orders = orderDao.findTimedOutOrders(orderPolicy.pendingThreshold(), EXPIRATION_BATCH_SIZE);
        } catch (DataAccessException ex) {
            throw new ServiceUnavailableException("逾時訂單檢查暫時無法執行。", ex);
        }

        int expired = 0;
        for (MemberOrderRecord order : orders) {
            Instant expiredAt = AppClock.nowInstant();
            int updated = orderDao.markExpired(order.id(), "PAYMENT_TIMEOUT", expiredAt);
            if (updated <= 0) {
                continue;
            }
            int released = reservationService.releaseSeats(order.id());
            reservationService.releaseQuota(order.id());
            sideEffectOutboxService.enqueueOrderExpired(
                    order.memberId(),
                    order.id(),
                    orderPolicy.pendingTimeoutMinutes());
            auditLogService.log(
                    "SYSTEM",
                    "scheduler",
                    "ORDER_EXPIRE",
                    "ORDER",
                    String.valueOf(order.id()),
                    "SUCCESS",
                    "pending-timeout-minutes=" + orderPolicy.pendingTimeoutMinutes() + ",released-seats=" + released);
            expired++;
        }
        if (expired > 0) {
            log.info("Expired {} pending order(s).", expired);
        }
        return expired;
    }

    @Transactional
    public OrderRepairSummary repairOrderStatuses() {
        int pendingToPaid = 0;
        int paidToCancelled = 0;
        int pendingToExpired = 0;
        int releasedTickets = 0;

        for (MemberOrderRecord order : orderDao.findPaidAtWithUnpaidStatus()) {
            if (!reservationService.ensureOrderSeatHolds(order)) {
                auditLogService.log(
                        "SYSTEM",
                        "repair-tool",
                        "ORDER_REPAIR",
                        "ORDER",
                        String.valueOf(order.id()),
                        "FAILED",
                        "paid-order-seat-hold-could-not-be-restored");
                continue;
            }
            Instant showStartAt = screeningResolver.resolve(order);
            if (showStartAt == null) {
                continue;
            }
            reservationService.reserveScreeningQuota(
                    order.id(),
                    order.memberId(),
                    order.movieId(),
                    order.showtimeId(),
                    showStartAt,
                    order.totalQty());
            int updated = orderDao.repairPaidStatus(order.id());
            if (updated > 0) {
                pendingToPaid += updated;
                sideEffectOutboxService.enqueuePaymentSucceeded(
                        order.memberId(),
                        order.id(),
                        order.totalPrice(),
                        "REPAIRED-" + order.id(),
                        order.paidAt() == null ? AppClock.nowInstant() : order.paidAt());
                auditLogService.log(
                        "SYSTEM",
                        "repair-tool",
                        "ORDER_REPAIR",
                        "ORDER",
                        String.valueOf(order.id()),
                        "SUCCESS",
                        "status=PAID");
            }
        }

        for (MemberOrderRecord order : orderDao.findCancelledAtWithPaidStatus()) {
            int updated = orderDao.repairCancelledStatus(order.id());
            if (updated > 0) {
                paidToCancelled += updated;
                releasedTickets += reservationService.releaseSeats(order.id());
                reservationService.releaseQuota(order.id());
                sideEffectOutboxService.enqueueOrderCancelled(
                        order.memberId(),
                        order.id(),
                        order.totalPrice(),
                        order.cancelledAt() == null ? AppClock.nowInstant() : order.cancelledAt());
                auditLogService.log(
                        "SYSTEM",
                        "repair-tool",
                        "ORDER_REPAIR",
                        "ORDER",
                        String.valueOf(order.id()),
                        "SUCCESS",
                        "status=CANCELLED");
            }
        }

        Instant threshold = orderPolicy.pendingThreshold();
        Instant expiredAt = AppClock.nowInstant();
        for (MemberOrderRecord order : orderDao.findTimedOutOrders(threshold, EXPIRATION_BATCH_SIZE)) {
            int updated = orderDao.markExpiredBefore(order.id(), threshold, expiredAt);
            if (updated > 0) {
                pendingToExpired += updated;
                releasedTickets += reservationService.releaseSeats(order.id());
                reservationService.releaseQuota(order.id());
                sideEffectOutboxService.enqueueOrderExpired(
                        order.memberId(),
                        order.id(),
                        orderPolicy.pendingTimeoutMinutes());
                auditLogService.log(
                        "SYSTEM",
                        "repair-tool",
                        "ORDER_REPAIR",
                        "ORDER",
                        String.valueOf(order.id()),
                        "SUCCESS",
                        "status=EXPIRED");
            }
        }

        releasedTickets += reservationDao.releaseInactiveOrderSeats();
        reservationDao.releaseInactiveOrderQuota();
        return new OrderRepairSummary(
                pendingToPaid,
                paidToCancelled,
                pendingToExpired,
                releasedTickets);
    }
}
