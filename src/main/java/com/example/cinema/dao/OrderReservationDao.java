package com.example.cinema.dao;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OrderReservationDao {

    private final JdbcTemplate jdbcTemplate;

    public OrderReservationDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Set<String> findHeldSeats(long orderId) {
        return new LinkedHashSet<>(jdbcTemplate.queryForList(
                "SELECT seat_id FROM member_tickets WHERE order_id = ? ORDER BY seat_id",
                String.class,
                orderId));
    }

    public void insertSeatHold(
            long orderId,
            long memberId,
            String movieId,
            String showtimeId,
            LocalDate showDate,
            Instant showStartAt,
            String auditorium,
            String seatId) {
        jdbcTemplate.update(
                "INSERT INTO member_tickets " +
                        "(order_id, member_id, movie_id, showtime_id, show_date, show_start_at, auditorium, seat_id) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                orderId,
                memberId,
                movieId,
                showtimeId,
                Date.valueOf(showDate),
                Timestamp.from(showStartAt),
                auditorium,
                seatId);
    }

    public int releaseSeats(long orderId) {
        return jdbcTemplate.update("DELETE FROM member_tickets WHERE order_id = ?", orderId);
    }

    public int countActiveTickets(
            long memberId,
            String movieId,
            String showtimeId,
            Instant showStartAt,
            Instant holdThreshold,
            Long excludedOrderId) {
        String excludedClause = excludedOrderId == null
                ? ""
                : " AND (mt.order_id IS NULL OR mt.order_id <> ?)";
        String sql = "SELECT COUNT(*) FROM member_tickets mt " +
                "LEFT JOIN member_orders mo ON mo.id = mt.order_id " +
                "WHERE mt.member_id = ? AND mt.movie_id = ? AND mt.showtime_id = ? AND mt.show_start_at = ? " +
                "AND (mt.order_id IS NULL OR mo.status = 'PAID' " +
                "OR (mo.status IN ('PENDING', 'FAILED') AND mo.created_at >= ?))" +
                excludedClause;
        Integer count = excludedOrderId == null
                ? jdbcTemplate.queryForObject(
                        sql,
                        Integer.class,
                        memberId,
                        movieId,
                        showtimeId,
                        Timestamp.from(showStartAt),
                        Timestamp.from(holdThreshold))
                : jdbcTemplate.queryForObject(
                        sql,
                        Integer.class,
                        memberId,
                        movieId,
                        showtimeId,
                        Timestamp.from(showStartAt),
                        Timestamp.from(holdThreshold),
                        excludedOrderId);
        return count == null ? 0 : count.intValue();
    }

    public int countQuotaSlots(long orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member_screening_quota_slots WHERE order_id = ?",
                Integer.class,
                orderId);
        return count == null ? 0 : count.intValue();
    }

    public int claimQuotaSlot(
            long memberId,
            String movieId,
            String showtimeId,
            Instant showStartAt,
            int slotNo,
            long orderId) {
        return jdbcTemplate.update(
                "INSERT IGNORE INTO member_screening_quota_slots " +
                        "(member_id, movie_id, showtime_id, show_start_at, slot_no, order_id) " +
                        "VALUES (?, ?, ?, ?, ?, ?)",
                memberId,
                movieId,
                showtimeId,
                Timestamp.from(showStartAt),
                slotNo,
                orderId);
    }

    public int releaseQuota(long orderId) {
        return jdbcTemplate.update(
                "DELETE FROM member_screening_quota_slots WHERE order_id = ?",
                orderId);
    }

    public ScreeningSnapshot findTicketSnapshot(long orderId) {
        return jdbcTemplate.queryForObject(
                "SELECT MIN(show_start_at) AS show_start_at, MIN(show_date) AS show_date " +
                        "FROM member_tickets WHERE order_id = ?",
                (resultSet, rowNum) -> {
                    Timestamp showStartAt = resultSet.getTimestamp("show_start_at");
                    Date showDate = resultSet.getDate("show_date");
                    return new ScreeningSnapshot(
                            showDate == null ? null : showDate.toLocalDate(),
                            showStartAt == null ? null : showStartAt.toInstant());
                },
                orderId);
    }

    public List<UpcomingBookingRow> findUpcomingBookings(long memberId, Instant now, LocalDate currentDate, int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        return jdbcTemplate.query(
                "SELECT COALESCE(mt.order_id, 0) AS order_id, mt.movie_id, mt.showtime_id, mt.auditorium, " +
                        "MIN(mt.show_start_at) AS show_start_at, MIN(mt.show_date) AS show_date, COUNT(*) AS qty " +
                        "FROM member_tickets mt " +
                        "LEFT JOIN member_orders mo ON mo.id = mt.order_id " +
                        "WHERE mt.member_id = ? " +
                        "AND (mt.order_id IS NULL OR mo.status = 'PAID') " +
                        "GROUP BY COALESCE(mt.order_id, 0), mt.movie_id, mt.showtime_id, mt.auditorium " +
                        "HAVING MIN(mt.show_start_at) > ? " +
                        "OR (CAST(MIN(mt.show_start_at) AS TIME) = CAST('00:00:00' AS TIME) " +
                        "AND MIN(mt.show_date) >= ?) " +
                        "ORDER BY MIN(mt.show_start_at) ASC LIMIT ?",
                (resultSet, rowNum) -> {
                    Timestamp showStartAt = resultSet.getTimestamp("show_start_at");
                    Date showDate = resultSet.getDate("show_date");
                    return new UpcomingBookingRow(
                            resultSet.getLong("order_id"),
                            resultSet.getString("movie_id"),
                            resultSet.getString("showtime_id"),
                            resultSet.getString("auditorium"),
                            resultSet.getInt("qty"),
                            showDate == null ? null : showDate.toLocalDate(),
                            showStartAt == null ? null : showStartAt.toInstant());
                },
                memberId,
                Timestamp.from(now),
                Date.valueOf(currentDate),
                safeLimit);
    }

    public int releaseInactiveOrderSeats() {
        return jdbcTemplate.update(
                "DELETE FROM member_tickets " +
                        "WHERE order_id IN (SELECT id FROM member_orders WHERE status IN ('CANCELLED', 'EXPIRED'))");
    }

    public int releaseInactiveOrderQuota() {
        return jdbcTemplate.update(
                "DELETE FROM member_screening_quota_slots " +
                        "WHERE order_id IN (SELECT id FROM member_orders WHERE status IN ('CANCELLED', 'EXPIRED'))");
    }

    public record ScreeningSnapshot(LocalDate showDate, Instant showStartAt) {
    }

    public record UpcomingBookingRow(
            long orderId,
            String movieId,
            String showtimeId,
            String auditorium,
            int ticketCount,
            LocalDate showDate,
            Instant showStartAt) {
    }
}
