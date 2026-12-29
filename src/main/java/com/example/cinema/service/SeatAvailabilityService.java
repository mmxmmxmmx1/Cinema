package com.example.cinema.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.example.cinema.config.AppClock;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.model.SeatLayout;
import com.example.cinema.model.SeatStatus;

/**
 * Reads persisted seat holds and builds the stable seat layout for a screening.
 */
@Service
public class SeatAvailabilityService {

    private static final int ROW_COUNT = 12;
    private static final int COLUMN_COUNT = 8;

    @Value("${app.order.pending-timeout-minutes:15}")
    private int pendingTimeoutMinutes = 15;

    @Value("${app.data-access.fallback-enabled:false}")
    private boolean fallbackEnabled;

    private JdbcTemplate jdbcTemplate;

    @Autowired(required = false)
    void injectJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void configureJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void configureFallbackEnabled(boolean fallbackEnabled) {
        this.fallbackEnabled = fallbackEnabled;
    }

    public SeatLayout getSeatLayout(String movieId, String showtimeId, Instant showStartAt) {
        if (showStartAt == null) {
            throw new IllegalArgumentException("Show start time is required");
        }
        return new SeatLayout(
                showtimeId,
                ROW_COUNT,
                COLUMN_COUNT,
                generateSeats(movieId, showtimeId, showStartAt));
    }

    private List<SeatStatus> generateSeats(String movieId, String showtimeId, Instant showStartAt) {
        Map<String, Boolean> reservedLookup = new HashMap<>();

        // Overlay real booked seats (persisted purchases).
        if (jdbcTemplate != null) {
            try {
                Instant holdThreshold = AppClock.nowInstant()
                        .minus(Math.max(1, pendingTimeoutMinutes), ChronoUnit.MINUTES);
                List<String> booked = jdbcTemplate.queryForList(
                        "SELECT mt.seat_id " +
                                "FROM member_tickets mt " +
                                "LEFT JOIN member_orders mo ON mo.id = mt.order_id " +
                                "WHERE mt.movie_id = ? AND mt.showtime_id = ? AND mt.show_start_at = ? " +
                                "AND (mt.order_id IS NULL OR mo.status = 'PAID' " +
                                "OR (mo.status IN ('PENDING', 'FAILED') AND mo.created_at >= ?))",
                        String.class,
                        movieId,
                        showtimeId,
                        Timestamp.from(showStartAt),
                        Timestamp.from(holdThreshold));
                for (String seatId : booked) {
                    if (seatId != null && !seatId.isBlank()) {
                        reservedLookup.put(seatId.trim(), Boolean.TRUE);
                    }
                }
            } catch (DataAccessException ex) {
                if (!fallbackEnabled) {
                    throw new ServiceUnavailableException("座位狀態暫時無法讀取。", ex);
                }
            }
        }

        List<SeatStatus> seats = new ArrayList<>(ROW_COUNT * COLUMN_COUNT);
        for (int row = 0; row < ROW_COUNT; row++) {
            for (int col = 0; col < COLUMN_COUNT; col++) {
                String seatId = buildSeatId(row, col);
                seats.add(new SeatStatus(seatId, reservedLookup.containsKey(seatId)));
            }
        }
        return seats;
    }

    private static String buildSeatId(int row, int column) {
        char rowLetter = (char) ('A' + row);
        return rowLetter + String.format("%02d", column + 1);
    }
}
