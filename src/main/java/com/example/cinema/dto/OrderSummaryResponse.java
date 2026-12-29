package com.example.cinema.dto;

import java.time.Instant;

public record OrderSummaryResponse(
        long orderId,
        String movieId,
        String showtimeId,
        String auditorium,
        int totalQty,
        int totalPrice,
        String status,
        Instant createdAt,
        Instant paidAt,
        Instant showStartAt,
        int durationMinutes) {

    public OrderSummaryResponse(
            long orderId,
            String movieId,
            String showtimeId,
            String auditorium,
            int totalQty,
            int totalPrice,
            String status,
            Instant createdAt,
            Instant paidAt,
            Instant showStartAt) {
        this(orderId, movieId, showtimeId, auditorium, totalQty, totalPrice, status,
                createdAt, paidAt, showStartAt, 0);
    }
}
