package com.example.cinema.model;

import java.time.Instant;

public record OrderSideEffectEvent(
        long id,
        String eventKey,
        OrderSideEffectType eventType,
        long memberId,
        long orderId,
        int amount,
        String detail,
        Instant happenedAt,
        int attemptCount) {
}
