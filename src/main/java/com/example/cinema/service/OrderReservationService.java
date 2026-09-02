package com.example.cinema.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.exception.TicketPurchaseConflictException;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.MemberOrderRecord;
import com.example.cinema.model.ShowtimeDetails;

@Service
public class OrderReservationService {

    private final OrderReservationDao reservationDao;
    private final MemberOrderDao orderDao;
    private final MovieService movieService;
    private final OrderPolicy orderPolicy;
    private final OrderScreeningResolver screeningResolver;

    public OrderReservationService(
            OrderReservationDao reservationDao,
            MemberOrderDao orderDao,
            MovieService movieService,
            OrderPolicy orderPolicy,
            OrderScreeningResolver screeningResolver) {
        this.reservationDao = reservationDao;
        this.orderDao = orderDao;
        this.movieService = movieService;
        this.orderPolicy = orderPolicy;
        this.screeningResolver = screeningResolver;
    }

    public void assertSeatsAvailable(ShowtimeDetails details, Collection<String> requestedSeatIds) {
        Set<String> requested = Set.copyOf(requestedSeatIds);
        Set<String> reserved = details.getSeatLayout().getSeats().stream()
                .filter(seat -> seat != null && seat.isReserved())
                .map(seat -> seat.getSeatId())
                .collect(Collectors.toSet());
        List<String> blocked = requested.stream().filter(reserved::contains).sorted().toList();
        if (!blocked.isEmpty()) {
            throw new TicketPurchaseConflictException("座位已被預訂：" + String.join(", ", blocked));
        }
    }

    public void enforcePerScreeningTicketCap(
            long memberId,
            String movieId,
            String showtimeId,
            int requestedCount,
            Long excludedOrderId) {
        Instant showStartAt = movieService.resolveShowStartInstant(movieId, showtimeId);
        Instant holdThreshold = AppClock.nowInstant()
                .minus(orderPolicy.pendingTimeoutMinutes(), ChronoUnit.MINUTES);
        int existing = reservationDao.countActiveTickets(
                memberId,
                movieId,
                showtimeId,
                showStartAt,
                holdThreshold,
                excludedOrderId);
        if (existing + requestedCount > OrderPolicy.MAX_TICKETS_PER_SCREENING_PER_MEMBER) {
            int remaining = Math.max(0, OrderPolicy.MAX_TICKETS_PER_SCREENING_PER_MEMBER - existing);
            throw new TicketPurchaseRuleViolationException(
                    "同一場次同一會員最多只能持有 4 張票（你已持有 " + existing + " 張，剩餘可買 " + remaining + " 張）。");
        }
    }

    public void reserveScreeningQuota(
            long orderId,
            long memberId,
            String movieId,
            String showtimeId,
            Instant showStartAt,
            int requestedCount) {
        int existingCount = reservationDao.countQuotaSlots(orderId);
        if (existingCount == requestedCount) {
            return;
        }
        if (existingCount != 0) {
            throw new IllegalStateException("訂單的會員場次購票配額資料不一致。");
        }

        int claimed = 0;
        try {
            for (int slotNo = 1;
                    slotNo <= OrderPolicy.MAX_TICKETS_PER_SCREENING_PER_MEMBER && claimed < requestedCount;
                    slotNo++) {
                claimed += reservationDao.claimQuotaSlot(
                        memberId,
                        movieId,
                        showtimeId,
                        showStartAt,
                        slotNo,
                        orderId);
            }
        } catch (DataAccessException ex) {
            throw new IllegalStateException("無法保留會員場次購票配額，請確認資料庫 migration 已完成。", ex);
        }
        if (claimed != requestedCount) {
            reservationDao.releaseQuota(orderId);
            throw new TicketPurchaseRuleViolationException("同一場次同一會員最多只能持有 4 張票。");
        }
    }

    public void reserveSeatsForOrder(
            long orderId,
            long memberId,
            String movieId,
            String showtimeId,
            String auditorium,
            Collection<String> seatIds,
            LocalDate showDate,
            Instant showStartAt) {
        for (String seatId : seatIds) {
            try {
                reservationDao.insertSeatHold(
                        orderId,
                        memberId,
                        movieId,
                        showtimeId,
                        showDate,
                        showStartAt,
                        auditorium,
                        seatId);
            } catch (DuplicateKeyException ex) {
                throw new TicketPurchaseConflictException("座位已被其他人搶先購買：" + seatId, ex);
            }
        }
    }

    public boolean ensureOrderSeatHolds(MemberOrderRecord order) {
        List<String> seatIds = orderDao.findSeatIds(order.id());
        if (seatIds.isEmpty()) {
            return false;
        }

        Set<String> expected = new LinkedHashSet<>(seatIds);
        Set<String> held = reservationDao.findHeldSeats(order.id());
        if (held.equals(expected)) {
            return true;
        }
        if (!held.isEmpty()) {
            return false;
        }

        Instant showStartAt = screeningResolver.resolveWithCurrentFallback(order);
        if (showStartAt == null) {
            return false;
        }
        LocalDate showDate = showStartAt.atZone(AppClock.zoneId()).toLocalDate();
        try {
            reserveSeatsForOrder(
                    order.id(),
                    order.memberId(),
                    order.movieId(),
                    order.showtimeId(),
                    order.auditorium(),
                    expected,
                    showDate,
                    showStartAt);
            return true;
        } catch (TicketPurchaseConflictException ex) {
            reservationDao.releaseSeats(order.id());
            return false;
        }
    }

    public Set<String> findHeldSeats(long orderId) {
        return reservationDao.findHeldSeats(orderId);
    }

    public int releaseSeats(long orderId) {
        return reservationDao.releaseSeats(orderId);
    }

    public void releaseQuota(long orderId) {
        reservationDao.releaseQuota(orderId);
    }
}
