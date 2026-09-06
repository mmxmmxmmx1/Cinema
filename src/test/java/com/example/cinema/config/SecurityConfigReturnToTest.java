package com.example.cinema.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("登入後站內導向驗證")
class SecurityConfigReturnToTest {

    @Test
    @DisplayName("應保留合法的站內路徑與查詢參數")
    void shouldAllowSameSitePath() {
        assertEquals(
                "/checkout/mv-02/showtimes/mv-02-st1?orderId=12",
                SecurityConfig.sanitizeReturnTo("/checkout/mv-02/showtimes/mv-02-st1?orderId=12"));
    }

    @Test
    @DisplayName("應拒絕外部、反斜線與編碼分隔符導向")
    void shouldRejectUnsafeRedirects() {
        assertNull(SecurityConfig.sanitizeReturnTo("https://evil.example/path"));
        assertNull(SecurityConfig.sanitizeReturnTo("//evil.example/path"));
        assertNull(SecurityConfig.sanitizeReturnTo("/\\evil.example/path"));
        assertNull(SecurityConfig.sanitizeReturnTo("/%5cevil.example/path"));
        assertNull(SecurityConfig.sanitizeReturnTo("/%2fevil.example/path"));
        assertNull(SecurityConfig.sanitizeReturnTo("/orders\r\nLocation:https://evil.example"));
    }
}
