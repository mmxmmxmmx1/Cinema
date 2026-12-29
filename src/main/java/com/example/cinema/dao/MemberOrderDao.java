package com.example.cinema.dao;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import com.example.cinema.config.AppClock;
import com.example.cinema.model.MemberOrderRecord;
import com.example.cinema.model.OrderStatus;

@Repository
public class MemberOrderDao {

    private static final String ORDER_COLUMNS =
            "id, member_id, movie_id, showtime_id, show_date, show_start_at, duration_minutes, auditorium, " +
                    "total_qty, unit_price, total_price, status, created_at, paid_at, cancelled_at, " +
                    "failed_at, expired_at, failure_reason, payment_attempts";

    private final JdbcTemplate jdbcTemplate;

    public MemberOrderDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insert(
            long memberId,
            String movieId,
            String showtimeId,
            LocalDate showDate,
            Instant showStartAt,
            int durationMinutes,
            String auditorium,
            int totalQty,
            int unitPrice,
            int totalPrice) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO member_orders " +
                            "(member_id, movie_id, showtime_id, show_date, show_start_at, duration_minutes, auditorium, total_qty, unit_price, total_price, status) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, memberId);
            statement.setString(2, movieId);
            statement.setString(3, showtimeId);
            statement.setDate(4, Date.valueOf(showDate));
            statement.setTimestamp(5, Timestamp.from(showStartAt));
            statement.setInt(6, durationMinutes);
            statement.setString(7, auditorium);
            statement.setInt(8, totalQty);
            statement.setInt(9, unitPrice);
            statement.setInt(10, totalPrice);
            return statement;
        }, keyHolder);
        return generatedId(keyHolder);
    }

    public void insertItems(long orderId, Collection<String> seatIds) {
        for (String seatId : seatIds) {
            jdbcTemplate.update(
                    "INSERT INTO member_order_items (order_id, seat_id) VALUES (?, ?)",
                    orderId,
                    seatId);
        }
    }

    public List<String> findSeatIds(long orderId) {
        return jdbcTemplate.queryForList(
                "SELECT seat_id FROM member_order_items WHERE order_id = ? ORDER BY seat_id",
                String.class,
                orderId);
    }

    public Optional<MemberOrderRecord> findById(long orderId) {
        return jdbcTemplate.query(
                "SELECT " + ORDER_COLUMNS + " FROM member_orders WHERE id = ?",
                this::mapOrder,
                orderId).stream().findFirst();
    }

    public Optional<MemberOrderRecord> findByIdForUpdate(long orderId) {
        return jdbcTemplate.query(
                "SELECT " + ORDER_COLUMNS + " FROM member_orders WHERE id = ? FOR UPDATE",
                this::mapOrder,
                orderId).stream().findFirst();
    }

    public int markPaid(long orderId, String reference, String paymentMode) {
        return markPaid(orderId, reference, paymentMode, AppClock.nowInstant());
    }

    public int markPaid(long orderId, String reference, String paymentMode, Instant paidAt) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'PAID', paid_at = ?, failed_at = NULL, expired_at = NULL, " +
                        "failure_reason = NULL, payment_reference = ?, payment_mode = ?, payment_attempts = payment_attempts + 1 " +
                        "WHERE id = ? AND status IN ('PENDING', 'FAILED')",
                Timestamp.from(paidAt),
                reference,
                paymentMode,
                orderId);
    }

    public int markFailed(long orderId, String paymentMode, String reference, String reason) {
        return markFailed(orderId, paymentMode, reference, reason, AppClock.nowInstant());
    }

    public int markFailed(
            long orderId,
            String paymentMode,
            String reference,
            String reason,
            Instant failedAt) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'FAILED', failed_at = ?, failure_reason = ?, " +
                        "payment_reference = ?, payment_mode = ?, payment_attempts = payment_attempts + 1 " +
                        "WHERE id = ? AND status IN ('PENDING', 'FAILED')",
                Timestamp.from(failedAt),
                reason,
                reference,
                paymentMode,
                orderId);
    }

    public int markExpired(long orderId, String reason) {
        return markExpired(orderId, reason, AppClock.nowInstant());
    }

    public int markExpired(long orderId, String reason, Instant expiredAt) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'EXPIRED', expired_at = ?, failure_reason = ? " +
                        "WHERE id = ? AND status IN ('PENDING', 'FAILED') " +
                        "AND NOT EXISTS (SELECT 1 FROM payment_transactions pt " +
                        "WHERE pt.order_id = member_orders.id " +
                        "AND pt.status IN ('PROCESSING', 'UNKNOWN', 'REQUIRES_REFUND'))",
                Timestamp.from(expiredAt),
                reason,
                orderId);
    }

    public int markExpiredBefore(long orderId, Instant threshold) {
        return markExpiredBefore(orderId, threshold, AppClock.nowInstant());
    }

    public int markExpiredBefore(long orderId, Instant threshold, Instant expiredAt) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'EXPIRED', expired_at = COALESCE(expired_at, ?), " +
                        "failure_reason = COALESCE(failure_reason, 'PAYMENT_TIMEOUT') " +
                        "WHERE id = ? AND status IN ('PENDING', 'FAILED') AND created_at < ? " +
                        "AND NOT EXISTS (SELECT 1 FROM payment_transactions pt " +
                        "WHERE pt.order_id = member_orders.id " +
                        "AND pt.status IN ('PROCESSING', 'UNKNOWN', 'REQUIRES_REFUND'))",
                Timestamp.from(expiredAt),
                orderId,
                Timestamp.from(threshold));
    }

    public int markCancelled(long orderId, OrderStatus expectedStatus) {
        return markCancelled(orderId, expectedStatus, AppClock.nowInstant());
    }

    public int markCancelled(long orderId, OrderStatus expectedStatus, Instant cancelledAt) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'CANCELLED', cancelled_at = ?, failure_reason = NULL " +
                        "WHERE id = ? AND status = ?",
                Timestamp.from(cancelledAt),
                orderId,
                expectedStatus.name());
    }

    public int repairPaidStatus(long orderId) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'PAID', failed_at = NULL, expired_at = NULL, failure_reason = NULL " +
                        "WHERE id = ? AND status IN ('PENDING', 'FAILED') AND paid_at IS NOT NULL",
                orderId);
    }

    public int repairCancelledStatus(long orderId) {
        return jdbcTemplate.update(
                "UPDATE member_orders SET status = 'CANCELLED' " +
                        "WHERE id = ? AND status = 'PAID' AND cancelled_at IS NOT NULL",
                orderId);
    }

    public List<OrderSummaryRow> findAllSummariesByMember(long memberId, int limit) {
        return findSummaryRows(
                "WHERE mo.member_id = ? ",
                memberId,
                limit);
    }

    public List<OrderSummaryRow> findPaidSummariesByMember(long memberId, int limit) {
        return findSummaryRows(
                "WHERE mo.member_id = ? AND mo.status = 'PAID' ",
                memberId,
                limit);
    }

    public List<OrderSummaryRow> findPaidSummariesByMemberAndWindow(
            long memberId,
            Instant now,
            boolean active,
            int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        String screeningStart = "COALESCE(mo.show_start_at, MIN(mt.show_start_at))";
        String screeningEnd = "TIMESTAMPADD(MINUTE, mo.duration_minutes, " + screeningStart + ")";
        String comparison = active ? " > ?" : " <= ?";
        String sql = "SELECT mo.id, mo.movie_id, mo.showtime_id, mo.auditorium, mo.total_qty, mo.total_price, mo.status, " +
                "mo.created_at, mo.paid_at, mo.duration_minutes, " + screeningStart + " AS show_start_at, " +
                "COALESCE(mo.show_date, MIN(mt.show_date)) AS show_date " +
                "FROM member_orders mo LEFT JOIN member_tickets mt ON mt.order_id = mo.id " +
                "WHERE mo.member_id = ? AND mo.status = 'PAID' " +
                "GROUP BY mo.id, mo.movie_id, mo.showtime_id, mo.show_date, mo.show_start_at, mo.auditorium, " +
                "mo.duration_minutes, mo.total_qty, mo.total_price, mo.status, mo.created_at, mo.paid_at " +
                "HAVING " + screeningStart + " IS NOT NULL AND " + screeningEnd + comparison +
                " ORDER BY " + screeningStart + (active ? " ASC" : " DESC") + " LIMIT ?";
        return jdbcTemplate.query(sql, this::mapSummary, memberId, Timestamp.from(now), safeLimit);
    }

    public List<MemberOrderRecord> findTimedOutOrders(Instant threshold, int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        return jdbcTemplate.query(
                "SELECT " + ORDER_COLUMNS + " FROM member_orders " +
                "WHERE status IN ('PENDING', 'FAILED') AND created_at <= ? " +
                        "AND NOT EXISTS (SELECT 1 FROM payment_transactions pt " +
                        "WHERE pt.order_id = member_orders.id " +
                        "AND pt.status IN ('PROCESSING', 'UNKNOWN', 'REQUIRES_REFUND')) " +
                        "ORDER BY created_at ASC, id ASC LIMIT ?",
                this::mapOrder,
                Timestamp.from(threshold),
                safeLimit);
    }

    public List<MemberOrderRecord> findPaidAtWithUnpaidStatus() {
        return jdbcTemplate.query(
                "SELECT " + ORDER_COLUMNS + " FROM member_orders " +
                        "WHERE status IN ('PENDING', 'FAILED') AND paid_at IS NOT NULL",
                this::mapOrder);
    }

    public List<MemberOrderRecord> findCancelledAtWithPaidStatus() {
        return jdbcTemplate.query(
                "SELECT " + ORDER_COLUMNS + " FROM member_orders " +
                        "WHERE status = 'PAID' AND cancelled_at IS NOT NULL",
                this::mapOrder);
    }

    private List<OrderSummaryRow> findSummaryRows(String whereClause, long memberId, int limit) {
        String sql = "SELECT mo.id, mo.movie_id, mo.showtime_id, mo.auditorium, mo.total_qty, mo.total_price, mo.status, " +
                "mo.created_at, mo.paid_at, mo.duration_minutes, " +
                "COALESCE(mo.show_start_at, MIN(mt.show_start_at)) AS show_start_at, " +
                "COALESCE(mo.show_date, MIN(mt.show_date)) AS show_date " +
                "FROM member_orders mo " +
                "LEFT JOIN member_tickets mt ON mt.order_id = mo.id " +
                whereClause +
                "GROUP BY mo.id, mo.movie_id, mo.showtime_id, mo.show_date, mo.show_start_at, mo.auditorium, " +
                "mo.duration_minutes, mo.total_qty, mo.total_price, mo.status, mo.created_at, mo.paid_at " +
                "ORDER BY mo.created_at DESC LIMIT " + limit;
        return jdbcTemplate.query(sql, this::mapSummary, memberId);
    }

    private MemberOrderRecord mapOrder(ResultSet resultSet, int rowNum) throws SQLException {
        return new MemberOrderRecord(
                resultSet.getLong("id"),
                resultSet.getLong("member_id"),
                resultSet.getString("movie_id"),
                resultSet.getString("showtime_id"),
                toLocalDate(resultSet.getDate("show_date")),
                toInstant(resultSet.getTimestamp("show_start_at")),
                resultSet.getInt("duration_minutes"),
                resultSet.getString("auditorium"),
                resultSet.getInt("total_qty"),
                resultSet.getInt("unit_price"),
                resultSet.getInt("total_price"),
                OrderStatus.fromDb(resultSet.getString("status")),
                toInstant(resultSet.getTimestamp("created_at")),
                toInstant(resultSet.getTimestamp("paid_at")),
                toInstant(resultSet.getTimestamp("cancelled_at")),
                toInstant(resultSet.getTimestamp("failed_at")),
                toInstant(resultSet.getTimestamp("expired_at")),
                resultSet.getString("failure_reason"),
                resultSet.getInt("payment_attempts"));
    }

    private OrderSummaryRow mapSummary(ResultSet resultSet, int rowNum) throws SQLException {
        return new OrderSummaryRow(
                resultSet.getLong("id"),
                resultSet.getString("movie_id"),
                resultSet.getString("showtime_id"),
                resultSet.getString("auditorium"),
                resultSet.getInt("total_qty"),
                resultSet.getInt("total_price"),
                OrderStatus.fromDb(resultSet.getString("status")),
                toInstant(resultSet.getTimestamp("created_at")),
                toInstant(resultSet.getTimestamp("paid_at")),
                toLocalDate(resultSet.getDate("show_date")),
                toInstant(resultSet.getTimestamp("show_start_at")),
                resultSet.getInt("duration_minutes"));
    }

    private static Instant toInstant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static LocalDate toLocalDate(Date value) {
        return value == null ? null : value.toLocalDate();
    }

    private static long generatedId(KeyHolder keyHolder) {
        if (keyHolder == null) {
            return 0L;
        }
        try {
            Number key = keyHolder.getKey();
            if (key != null) {
                return key.longValue();
            }
        } catch (Exception ignored) {
        }
        Map<String, Object> keys = keyHolder.getKeys();
        if (keys == null || keys.isEmpty()) {
            return 0L;
        }
        Object key = keys.getOrDefault("id", keys.get("ID"));
        return key instanceof Number number ? number.longValue() : 0L;
    }

    public record OrderSummaryRow(
            long orderId,
            String movieId,
            String showtimeId,
            String auditorium,
            int totalQty,
            int totalPrice,
            OrderStatus status,
            Instant createdAt,
            Instant paidAt,
            LocalDate showDate,
            Instant showStartAt,
            int durationMinutes) {

        public OrderSummaryRow(
                long orderId,
                String movieId,
                String showtimeId,
                String auditorium,
                int totalQty,
                int totalPrice,
                OrderStatus status,
                Instant createdAt,
                Instant paidAt,
                LocalDate showDate,
                Instant showStartAt) {
            this(orderId, movieId, showtimeId, auditorium, totalQty, totalPrice, status,
                    createdAt, paidAt, showDate, showStartAt, 0);
        }
    }
}
