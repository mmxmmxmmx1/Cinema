package com.example.cinema.model;

import java.util.Locale;

public enum OrderStatus {
    PENDING,
    PAID,
    FAILED,
    EXPIRED,
    CANCELLED;

    public static OrderStatus fromDb(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("訂單狀態不可為空。");
        }
        try {
            return OrderStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("未知的訂單狀態：" + raw, ex);
        }
    }

    public boolean canTransitionTo(OrderStatus next) {
        if (next == null || next == this) {
            return true;
        }
        return switch (this) {
            case PENDING -> next == PAID || next == FAILED || next == EXPIRED || next == CANCELLED;
            case FAILED -> next == PAID || next == CANCELLED || next == EXPIRED;
            case PAID -> next == CANCELLED;
            case EXPIRED, CANCELLED -> false;
        };
    }
}
