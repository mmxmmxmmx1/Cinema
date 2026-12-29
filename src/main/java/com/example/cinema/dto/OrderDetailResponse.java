package com.example.cinema.dto;

import java.time.Instant;
import java.util.List;

public record OrderDetailResponse(
        long orderId,
        String movieId,
        String showtimeId,
        String auditorium,
        int totalQty,
        int unitPrice,
        int totalPrice,
        String status,
        Instant createdAt,
        Instant paidAt,
        Instant showStartAt,
        Instant cancelledAt,
        Instant failedAt,
        Instant expiredAt,
        String failureReason,
        int paymentAttempts,
        List<String> seatIds,
        int durationMinutes) {

    public OrderDetailResponse(
            long orderId,
            String movieId,
            String showtimeId,
            String auditorium,
            int totalQty,
            int unitPrice,
            int totalPrice,
            String status,
            Instant createdAt,
            Instant paidAt,
            Instant showStartAt,
            Instant cancelledAt,
            Instant failedAt,
            Instant expiredAt,
            String failureReason,
            int paymentAttempts,
            List<String> seatIds) {
        this(orderId, movieId, showtimeId, auditorium, totalQty, unitPrice, totalPrice, status,
                createdAt, paidAt, showStartAt, cancelledAt, failedAt, expiredAt, failureReason,
                paymentAttempts, seatIds, 0);
    }
}
