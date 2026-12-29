package com.example.cinema.model;

import java.time.Instant;
import java.time.LocalDate;

public record MemberOrderRecord(
        long id,
        long memberId,
        String movieId,
        String showtimeId,
        LocalDate showDate,
        Instant showStartAt,
        int durationMinutes,
        String auditorium,
        int totalQty,
        int unitPrice,
        int totalPrice,
        OrderStatus status,
        Instant createdAt,
        Instant paidAt,
        Instant cancelledAt,
        Instant failedAt,
        Instant expiredAt,
        String failureReason,
        int paymentAttempts) {

    public MemberOrderRecord(
            long id,
            long memberId,
            String movieId,
            String showtimeId,
            LocalDate showDate,
            Instant showStartAt,
            String auditorium,
            int totalQty,
            int unitPrice,
            int totalPrice,
            OrderStatus status,
            Instant createdAt,
            Instant paidAt,
            Instant cancelledAt,
            Instant failedAt,
            Instant expiredAt,
            String failureReason,
            int paymentAttempts) {
        this(id, memberId, movieId, showtimeId, showDate, showStartAt, 0, auditorium,
                totalQty, unitPrice, totalPrice, status, createdAt, paidAt, cancelledAt,
                failedAt, expiredAt, failureReason, paymentAttempts);
    }
}
