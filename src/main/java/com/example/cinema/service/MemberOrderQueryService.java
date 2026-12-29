package com.example.cinema.service;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.MemberOrderDao.OrderSummaryRow;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.dto.OrderDetailResponse;
import com.example.cinema.dto.OrderSummaryResponse;
import com.example.cinema.dto.UpcomingBookingResponse;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.MemberOrderRecord;
import com.example.cinema.model.Movie;
import com.example.cinema.model.User;
import com.example.cinema.dao.UserDao;

@Service
public class MemberOrderQueryService {

    private static final DateTimeFormatter SHOW_START_FORMATTER = DateTimeFormatter.ofPattern("MM/dd HH:mm");

    private final UserDao userDao;
    private final MemberOrderDao orderDao;
    private final OrderReservationDao reservationDao;
    private final MovieService movieService;
    private final OrderScreeningResolver screeningResolver;

    public MemberOrderQueryService(
            UserDao userDao,
            MemberOrderDao orderDao,
            OrderReservationDao reservationDao,
            MovieService movieService,
            OrderScreeningResolver screeningResolver) {
        this.userDao = userDao;
        this.orderDao = orderDao;
        this.reservationDao = reservationDao;
        this.movieService = movieService;
        this.screeningResolver = screeningResolver;
    }

    public List<OrderSummaryResponse> listPaidOrders(String memberUsername) {
        User member = loadMember(memberUsername);
        return paidRows(member.getId()).stream().map(PaidOrderRow::summary).toList();
    }

    public List<OrderSummaryResponse> listAllOrders(String memberUsername, int limit) {
        User member = loadMember(memberUsername);
        int safeLimit = Math.max(1, Math.min(500, limit));
        return orderDao.findAllSummariesByMember(member.getId(), safeLimit).stream()
                .map(this::toSummary)
                .toList();
    }

    public List<OrderSummaryResponse> listActiveOrders(String memberUsername, int limit) {
        User member = loadMember(memberUsername);
        int safeLimit = Math.max(1, Math.min(20, limit));
        Instant now = AppClock.nowInstant();
        List<PaidOrderRow> rows = paidRows(member.getId(), now, true, safeLimit);
        return rows.stream()
                .map(PaidOrderRow::summary)
                .toList();
    }

    public List<OrderSummaryResponse> listHistoryOrders(String memberUsername, int limit) {
        User member = loadMember(memberUsername);
        int safeLimit = Math.max(1, Math.min(20, limit));
        Instant now = AppClock.nowInstant();
        List<PaidOrderRow> rows = paidRows(member.getId(), now, false, safeLimit);
        return rows.stream()
                .map(PaidOrderRow::summary)
                .toList();
    }

    public List<UpcomingBookingResponse> listUpcomingBookings(String memberUsername, int limit) {
        User member = loadMember(memberUsername);
        int safeLimit = Math.max(1, Math.min(20, limit));
        Instant now = AppClock.nowInstant();
        var rows = reservationDao.findUpcomingBookings(
                member.getId(),
                now,
                now.atZone(AppClock.zoneId()).toLocalDate(),
                safeLimit);
        Map<String, Movie> movieSnapshot = movieService.getMovieCatalogSnapshot(
                rows.stream().map(row -> row.movieId()).toList());
        return rows.stream()
                .map(row -> {
                    Movie movie = movieSnapshot.get(row.movieId());
                    String movieTitle = movie == null ? row.movieId() : movie.getTitle();
                    Instant showStartAt = screeningResolver.resolve(
                            row.movieId(),
                            row.showtimeId(),
                            row.showDate(),
                            row.showStartAt());
                    return new UpcomingBookingResponse(
                            row.orderId(),
                            row.movieId(),
                            movieTitle,
                            row.showtimeId(),
                            row.auditorium(),
                            row.ticketCount(),
                            showStartAt,
                            formatShowStart(showStartAt));
                })
                .filter(row -> row.showStartAt() != null && row.showStartAt().isAfter(now))
                .sorted(Comparator.comparing(UpcomingBookingResponse::showStartAt))
                .toList();
    }

    public OrderDetailResponse getOrder(String memberUsername, long orderId) {
        User member = loadMember(memberUsername);
        return getOrderDetail(member.getId(), orderId);
    }

    OrderDetailResponse getOrderDetail(long memberId, long orderId) {
        MemberOrderRecord order = requireOrder(orderId);
        if (order.memberId() != memberId) {
            throw new TicketPurchaseRuleViolationException("無權限查看此訂單。");
        }
        Instant showStartAt = screeningResolver.resolve(order);
        return new OrderDetailResponse(
                order.id(),
                order.movieId(),
                order.showtimeId(),
                order.auditorium(),
                order.totalQty(),
                order.unitPrice(),
                order.totalPrice(),
                order.status().name(),
                order.createdAt(),
                order.paidAt(),
                showStartAt,
                order.cancelledAt(),
                order.failedAt(),
                order.expiredAt(),
                order.failureReason(),
                order.paymentAttempts(),
                orderDao.findSeatIds(orderId),
                order.durationMinutes());
    }

    private List<PaidOrderRow> paidRows(long memberId) {
        return orderDao.findPaidSummariesByMember(memberId, 200).stream()
                .map(row -> {
                    OrderSummaryResponse summary = toSummary(row);
                    return new PaidOrderRow(summary, summary.showStartAt(), row.durationMinutes());
                })
                .toList();
    }

    private List<PaidOrderRow> paidRows(long memberId, Instant now, boolean active, int limit) {
        return orderDao.findPaidSummariesByMemberAndWindow(memberId, now, active, limit).stream()
                .map(row -> {
                    OrderSummaryResponse summary = toSummary(row);
                    return new PaidOrderRow(summary, summary.showStartAt(), row.durationMinutes());
                })
                .toList();
    }

    private OrderSummaryResponse toSummary(OrderSummaryRow row) {
        Instant showStartAt = screeningResolver.resolveWithCurrentFallback(
                row.movieId(),
                row.showtimeId(),
                row.showDate(),
                row.showStartAt());
        return new OrderSummaryResponse(
                row.orderId(),
                row.movieId(),
                row.showtimeId(),
                row.auditorium(),
                row.totalQty(),
                row.totalPrice(),
                row.status().name(),
                row.createdAt(),
                row.paidAt(),
                showStartAt,
                row.durationMinutes());
    }

    private boolean isUpcomingOrInProgress(PaidOrderRow row, Instant now) {
        Instant showEnd = row.showStartAt().plus(Math.max(0, row.durationMinutes()), ChronoUnit.MINUTES);
        return showEnd.isAfter(now);
    }

    private MemberOrderRecord requireOrder(long orderId) {
        return orderDao.findById(orderId)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到訂單。"));
    }

    private User loadMember(String username) {
        return userDao.findMemberByUsername(username)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到會員帳號。"));
    }

    private static String formatShowStart(Instant showStartAt) {
        return showStartAt == null ? "" : AppClock.format(showStartAt, SHOW_START_FORMATTER);
    }

    private record PaidOrderRow(OrderSummaryResponse summary, Instant showStartAt, int durationMinutes) {
    }
}
