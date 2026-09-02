package com.example.cinema.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("應用程式時區")
class AppClockTest {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    @AfterEach
    void restoreDefaultZone() {
        new AppClock("Asia/Taipei");
    }

    @Test
    @DisplayName("共用 formatter 每次都應採用目前設定的時區")
    void shouldFormatWithCurrentZoneOnEveryCall() {
        Instant value = Instant.parse("2026-02-12T00:50:00Z");

        new AppClock("UTC");
        assertEquals("2026-02-12 00:50", AppClock.format(value, FORMATTER));

        new AppClock("Asia/Taipei");
        assertEquals("2026-02-12 08:50", AppClock.format(value, FORMATTER));
    }
}
