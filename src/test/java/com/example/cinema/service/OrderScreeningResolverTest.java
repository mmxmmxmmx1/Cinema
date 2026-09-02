package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.model.Showtime;

@ExtendWith(MockitoExtension.class)
@DisplayName("訂單場次時間解析")
class OrderScreeningResolverTest {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Taipei");
    private static final LocalDate SHOW_DATE = LocalDate.of(2026, 2, 12);

    @Mock
    private MovieService movieService;

    @Mock
    private OrderReservationDao reservationDao;

    private TimeZone originalTimeZone;
    private OrderScreeningResolver resolver;

    @BeforeEach
    void setUp() {
        originalTimeZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        new AppClock(BUSINESS_ZONE.getId());
        resolver = new OrderScreeningResolver(movieService, reservationDao);
    }

    @AfterEach
    void restoreTimeZone() {
        TimeZone.setDefault(originalTimeZone);
        new AppClock(BUSINESS_ZONE.getId());
    }

    @Test
    @DisplayName("UTC JDBC 轉換出的午夜占位值應還原為場次時間")
    void shouldResolveJdbcMidnightPlaceholderOnUtcHost() {
        when(movieService.getShowtime("mv-02", "mv-02-st1"))
                .thenReturn(Optional.of(new Showtime("mv-02-st1", "08:50", 180, "1號廳")));
        Instant jdbcMidnight = ZonedDateTime.of(SHOW_DATE, LocalTime.MIDNIGHT, ZoneId.of("UTC")).toInstant();

        Instant result = resolver.resolve("mv-02", "mv-02-st1", SHOW_DATE, jdbcMidnight);

        assertEquals(ZonedDateTime.of(SHOW_DATE, LocalTime.of(8, 50), BUSINESS_ZONE).toInstant(), result);
    }

    @Test
    @DisplayName("非午夜時間應保留訂單快照")
    void shouldKeepNonMidnightSnapshot() {
        Instant snapshot = ZonedDateTime.of(SHOW_DATE, LocalTime.of(10, 20), BUSINESS_ZONE).toInstant();

        Instant result = resolver.resolve("mv-02", "mv-02-st1", SHOW_DATE, snapshot);

        assertSame(snapshot, result);
    }
}
