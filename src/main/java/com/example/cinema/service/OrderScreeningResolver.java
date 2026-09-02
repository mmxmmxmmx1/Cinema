package com.example.cinema.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.springframework.stereotype.Component;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.dao.OrderReservationDao.ScreeningSnapshot;
import com.example.cinema.model.MemberOrderRecord;

@Component
public class OrderScreeningResolver {

    private final MovieService movieService;
    private final OrderReservationDao reservationDao;

    public OrderScreeningResolver(MovieService movieService, OrderReservationDao reservationDao) {
        this.movieService = movieService;
        this.reservationDao = reservationDao;
    }

    public Instant resolve(MemberOrderRecord order) {
        Instant resolved = resolve(
                order.movieId(),
                order.showtimeId(),
                order.showDate(),
                order.showStartAt());
        if (resolved != null) {
            return resolved;
        }

        ScreeningSnapshot ticketSnapshot = reservationDao.findTicketSnapshot(order.id());
        resolved = resolve(
                order.movieId(),
                order.showtimeId(),
                ticketSnapshot == null ? null : ticketSnapshot.showDate(),
                ticketSnapshot == null ? null : ticketSnapshot.showStartAt());
        return resolved;
    }

    public Instant resolveWithCurrentFallback(MemberOrderRecord order) {
        Instant resolved = resolve(order);
        return resolved != null ? resolved : resolveCurrent(order.movieId(), order.showtimeId());
    }

    public Instant resolve(
            String movieId,
            String showtimeId,
            LocalDate showDate,
            Instant showStartAt) {
        if (showStartAt != null && !isMidnightPlaceholder(showStartAt, showDate)) {
            return showStartAt;
        }
        if (showDate != null) {
            LocalTime start = movieService.getShowtime(movieId, showtimeId)
                    .map(showtime -> parseStart(showtime.getStartTime()))
                    .orElse(null);
            if (start != null) {
                return ZonedDateTime.of(showDate, start, AppClock.zoneId()).toInstant();
            }
        }
        return showStartAt;
    }

    public Instant resolveWithCurrentFallback(
            String movieId,
            String showtimeId,
            LocalDate showDate,
            Instant showStartAt) {
        Instant resolved = resolve(movieId, showtimeId, showDate, showStartAt);
        return resolved != null ? resolved : resolveCurrent(movieId, showtimeId);
    }

    private Instant resolveCurrent(String movieId, String showtimeId) {
        try {
            return movieService.resolveShowStartInstant(movieId, showtimeId);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static boolean isMidnightPlaceholder(Instant value, LocalDate showDate) {
        if (value == null || showDate == null) {
            return false;
        }

        ZoneId businessZone = AppClock.zoneId();
        if (isMidnightOnShowDate(value, showDate, businessZone)) {
            return true;
        }

        ZoneId jdbcZone = ZoneId.systemDefault();
        return !jdbcZone.equals(businessZone)
                && isMidnightOnShowDate(value, showDate, jdbcZone);
    }

    private static boolean isMidnightOnShowDate(Instant value, LocalDate showDate, ZoneId zoneId) {
        ZonedDateTime localValue = value.atZone(zoneId);
        return localValue.toLocalDate().equals(showDate)
                && localValue.toLocalTime().equals(LocalTime.MIDNIGHT);
    }

    private static LocalTime parseStart(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(value.trim());
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
