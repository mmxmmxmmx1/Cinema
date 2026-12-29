package com.example.cinema.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.UserDao;
import com.example.cinema.dto.OrderDetailResponse;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.MemberOrderRecord;
import com.example.cinema.model.OrderStatus;
import com.example.cinema.model.ShowtimeDetails;
import com.example.cinema.model.User;

@Service
public class MemberOrderService {

    private final UserDao userDao;
    private final MemberOrderDao orderDao;
    private final MovieService movieService;
    private final OrderPolicy orderPolicy;
    private final OrderReservationService reservationService;
    private final OrderPaymentService paymentService;
    private final OrderScreeningResolver screeningResolver;
    private final MemberOrderQueryService queryService;
    private final OrderSideEffectOutboxService sideEffectOutboxService;
    private final AuditLogService auditLogService;

    public MemberOrderService(
            UserDao userDao,
            MemberOrderDao orderDao,
            MovieService movieService,
            OrderPolicy orderPolicy,
            OrderReservationService reservationService,
            OrderPaymentService paymentService,
            OrderScreeningResolver screeningResolver,
            MemberOrderQueryService queryService,
            OrderSideEffectOutboxService sideEffectOutboxService,
            AuditLogService auditLogService) {
        this.userDao = userDao;
        this.orderDao = orderDao;
        this.movieService = movieService;
        this.orderPolicy = orderPolicy;
        this.reservationService = reservationService;
        this.paymentService = paymentService;
        this.screeningResolver = screeningResolver;
        this.queryService = queryService;
        this.sideEffectOutboxService = sideEffectOutboxService;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public OrderDetailResponse createOrder(
            String memberUsername,
            String movieId,
            String showtimeId,
            Collection<String> seatIds) {
        Set<String> requested = orderPolicy.normalizeSeatIds(seatIds);
        User member = loadAndLockMember(memberUsername);
        movieService.assertMovieEnabledForOrder(movieId);

        if (!movieService.isBookingWindowOpenNow()) {
            throw new TicketPurchaseRuleViolationException("目前非訂票時段（每日 07:00 - 22:45）。");
        }
        if (!movieService.isShowtimeOpenForPurchase(movieId, showtimeId)) {
            throw new TicketPurchaseRuleViolationException("此場次已開演或已結束，請選擇其他場次。");
        }

        ShowtimeDetails details = movieService.getShowtimeDetails(movieId, showtimeId);
        String auditorium = details.getShowtime().getAuditorium();
        int durationMinutes = details.getShowtime().getDurationMinutes();
        reservationService.assertSeatsAvailable(details, requested);
        reservationService.enforcePerScreeningTicketCap(
                member.getId(),
                movieId,
                showtimeId,
                requested.size(),
                null);

        Instant showStartAt = movieService.resolveShowStartInstant(movieId, showtimeId);
        LocalDate showDate = showStartAt.atZone(AppClock.zoneId()).toLocalDate();
        int totalPrice = OrderPolicy.UNIT_PRICE * requested.size();
        long orderId = orderDao.insert(
                member.getId(),
                movieId,
                showtimeId,
                showDate,
                showStartAt,
                durationMinutes,
                auditorium,
                requested.size(),
                OrderPolicy.UNIT_PRICE,
                totalPrice);
        if (orderId <= 0) {
            throw new TicketPurchaseRuleViolationException("建立訂單失敗：無法取得訂單編號。");
        }

        reservationService.reserveScreeningQuota(
                orderId,
                member.getId(),
                movieId,
                showtimeId,
                showStartAt,
                requested.size());
        orderDao.insertItems(orderId, requested);
        reservationService.reserveSeatsForOrder(
                orderId,
                member.getId(),
                movieId,
                showtimeId,
                auditorium,
                requested,
                showDate,
                showStartAt);

        sideEffectOutboxService.enqueueOrderCreated(member.getId(), orderId, totalPrice);
        auditLogService.log(
                "MEMBER",
                String.valueOf(member.getId()),
                "ORDER_CREATE",
                "ORDER",
                String.valueOf(orderId),
                "SUCCESS",
                "movie=" + movieId + ",showtime=" + showtimeId + ",qty=" + requested.size() + ",amount=" + totalPrice);
        return queryService.getOrderDetail(member.getId(), orderId);
    }

    public OrderDetailResponse payOrder(
            String memberUsername,
            long orderId,
            PaymentMode mode,
            String idempotencyKey) {
        return paymentService.payOrder(memberUsername, orderId, mode, idempotencyKey);
    }

    @Transactional
    public OrderDetailResponse cancelOrder(String memberUsername, long orderId) {
        User member = loadAndLockMember(memberUsername);
        MemberOrderRecord order = requireOrderForUpdate(orderId);
        if (order.memberId() != member.getId()) {
            throw new TicketPurchaseRuleViolationException("無權限操作此訂單。");
        }
        paymentService.assertCancellationAllowed(orderId);
        if (!(order.status() == OrderStatus.PENDING
                || order.status() == OrderStatus.FAILED
                || order.status() == OrderStatus.PAID)) {
            throw new TicketPurchaseRuleViolationException("此訂單目前狀態為 " + order.status() + "，無法取消。");
        }

        Instant showStartAt = order.status() == OrderStatus.PAID ? screeningResolver.resolve(order) : null;
        OrderPolicy.CancellationDecision decision = orderPolicy.evaluateCancellation(order.status(), showStartAt);
        if (!decision.allowed()) {
            throw new TicketPurchaseRuleViolationException(decision.reason());
        }
        if (!order.status().canTransitionTo(OrderStatus.CANCELLED)) {
            throw new TicketPurchaseRuleViolationException("此訂單狀態不允許取消。");
        }

        Instant cancelledAt = AppClock.nowInstant();
        int updated = orderDao.markCancelled(orderId, order.status(), cancelledAt);
        if (updated != 1) {
            throw new TicketPurchaseRuleViolationException("訂單狀態已被其他操作更新，請重新查詢後再試。");
        }
        int released = reservationService.releaseSeats(orderId);
        reservationService.releaseQuota(orderId);
        sideEffectOutboxService.enqueueOrderCancelled(
                member.getId(),
                orderId,
                order.totalPrice(),
                cancelledAt);
        auditLogService.log(
                "MEMBER",
                String.valueOf(member.getId()),
                "ORDER_CANCEL",
                "ORDER",
                String.valueOf(orderId),
                "SUCCESS",
                "fromStatus=" + order.status() + ",releasedSeats=" + released);
        return queryService.getOrderDetail(member.getId(), orderId);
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
}
