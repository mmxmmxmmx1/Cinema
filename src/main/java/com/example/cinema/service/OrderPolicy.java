package com.example.cinema.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.cinema.config.AppClock;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.OrderStatus;

@Component
public class OrderPolicy {

    public static final int MAX_TICKETS_PER_ORDER = 4;
    public static final int MAX_TICKETS_PER_SCREENING_PER_MEMBER = 4;
    public static final int UNIT_PRICE = 300;
    public static final Duration PAID_CANCELLATION_CUTOFF = Duration.ofMinutes(30);

    private final int pendingTimeoutMinutes;

    public OrderPolicy(@Value("${app.order.pending-timeout-minutes:15}") int pendingTimeoutMinutes) {
        this.pendingTimeoutMinutes = Math.max(1, pendingTimeoutMinutes);
    }

    public Set<String> normalizeSeatIds(Collection<String> seatIds) {
        if (seatIds == null || seatIds.isEmpty()) {
            throw new TicketPurchaseRuleViolationException("請至少選擇 1 個座位。");
        }
        Set<String> requested = seatIds.stream()
                .filter(seatId -> seatId != null && !seatId.isBlank())
                .map(String::trim)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (requested.isEmpty()) {
            throw new TicketPurchaseRuleViolationException("請至少選擇 1 個座位。");
        }
        if (requested.size() > MAX_TICKETS_PER_ORDER) {
            throw new TicketPurchaseRuleViolationException("一次最多只能買 4 張票。");
        }
        return requested;
    }

    public boolean isPastPendingTimeout(Instant createdAt) {
        return createdAt != null
                && !createdAt.plus(pendingTimeoutMinutes, ChronoUnit.MINUTES).isAfter(AppClock.nowInstant());
    }

    public Instant pendingThreshold() {
        return AppClock.nowInstant().minus(pendingTimeoutMinutes, ChronoUnit.MINUTES);
    }

    public int pendingTimeoutMinutes() {
        return pendingTimeoutMinutes;
    }

    public CancellationDecision evaluateCancellation(OrderStatus status, Instant showStartAt) {
        if (status == OrderStatus.PENDING || status == OrderStatus.FAILED) {
            return new CancellationDecision(true, null);
        }
        if (status != OrderStatus.PAID) {
            return new CancellationDecision(false, "此訂單狀態不可取消。");
        }
        if (showStartAt == null) {
            return new CancellationDecision(false, "找不到場次開演時間，無法取消。");
        }
        Instant deadline = showStartAt.minus(PAID_CANCELLATION_CUTOFF);
        if (!AppClock.nowInstant().isBefore(deadline)) {
            return new CancellationDecision(false, "開演前 30 分鐘內與開演後不可取消訂單。");
        }
        return new CancellationDecision(true, null);
    }

    public record CancellationDecision(boolean allowed, String reason) {
    }
}
