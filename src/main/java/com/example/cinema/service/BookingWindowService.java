package com.example.cinema.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;

import org.springframework.stereotype.Service;

import com.example.cinema.config.AppClock;
import com.example.cinema.model.Showtime;

/**
 * Encapsulates the cinema's operational-day and booking-window rules.
 */
@Service
public class BookingWindowService {

    private static final LocalTime BOOKING_OPEN_TIME = LocalTime.of(7, 0);
    private static final LocalTime BOOKING_WARNING_TIME = LocalTime.of(22, 40);
    private static final LocalTime BOOKING_CLOSE_TIME = LocalTime.of(22, 45);
    private static final LocalTime OPERATIONAL_DAY_START = LocalTime.of(5, 0);

    public LocalDate currentOperationalDate() {
        LocalDate today = AppClock.today();
        LocalTime now = AppClock.nowLocalTime();
        return now.isBefore(OPERATIONAL_DAY_START) ? today.minusDays(1) : today;
    }

    public Instant resolveShowStartInstant(Showtime showtime) {
        if (showtime == null) {
            throw new IllegalArgumentException("Showtime is required");
        }
        LocalTime start = LocalTime.parse(showtime.getStartTime());
        LocalDate operationalDate = currentOperationalDate();
        LocalDate showDate = start.isBefore(OPERATIONAL_DAY_START)
                ? operationalDate.plusDays(1)
                : operationalDate;
        return ZonedDateTime.of(showDate, start, AppClock.zoneId()).toInstant();
    }

    public boolean isShowtimeOpenForPurchase(Showtime showtime) {
        try {
            return isBookingWindowOpenNow()
                    && resolveShowStartInstant(showtime).isAfter(AppClock.nowInstant());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public boolean isBookingWindowOpenNow() {
        return isBookingWindowOpen(AppClock.nowLocalTime());
    }

    public BookingWindowState getBookingWindowStatus() {
        LocalTime now = AppClock.nowLocalTime();
        boolean open = isBookingWindowOpen(now);
        boolean warning = isBookingWarning(now);
        String message = "";
        if (warning) {
            message = "提醒：22:45 將強制停止訂票，請於 22:45 前完成付款。";
        } else if (!open) {
            message = now.isBefore(BOOKING_OPEN_TIME)
                    ? "目前尚未開放訂票（每日 07:00 開放）。"
                    : "今日訂票已於 22:45 截止，請明日 07:00 再次訂購。";
        }
        return new BookingWindowState(open, warning, now, BOOKING_OPEN_TIME, BOOKING_CLOSE_TIME, message);
    }

    boolean isBookingWindowOpen(LocalTime now) {
        if (now == null) {
            return false;
        }
        return !now.isBefore(BOOKING_OPEN_TIME) && now.isBefore(BOOKING_CLOSE_TIME);
    }

    boolean isBookingWarning(LocalTime now) {
        if (now == null) {
            return false;
        }
        return !now.isBefore(BOOKING_WARNING_TIME) && now.isBefore(BOOKING_CLOSE_TIME);
    }

    static int operationalMinute(LocalTime start) {
        int minute = start.getHour() * 60 + start.getMinute();
        return start.isBefore(OPERATIONAL_DAY_START) ? minute + 24 * 60 : minute;
    }

    public record BookingWindowState(
            boolean bookingOpen,
            boolean warning,
            LocalTime now,
            LocalTime openTime,
            LocalTime closeTime,
            String message) {
    }
}
