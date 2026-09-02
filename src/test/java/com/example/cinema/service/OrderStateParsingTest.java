package com.example.cinema.service;

import com.example.cinema.model.OrderStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("訂單與付款狀態解析")
class OrderStateParsingTest {

    @Test
    @DisplayName("未知訂單狀態不得被當成 PENDING")
    void shouldRejectUnknownOrderStatus() {
        assertThrows(IllegalStateException.class, () -> OrderStatus.fromDb("BROKEN"));
        assertThrows(IllegalStateException.class, () -> OrderStatus.fromDb(null));
    }

    @Test
    @DisplayName("未知付款模式不得被當成 SUCCESS")
    void shouldRejectUnknownPaymentMode() {
        assertThrows(IllegalArgumentException.class, () -> PaymentMode.fromNullable("BROKEN"));
        assertEquals(PaymentMode.SUCCESS, PaymentMode.fromNullable(null));
        assertEquals(PaymentMode.SUCCESS, PaymentMode.fromNullable(" "));
    }
}
