package com.example.cinema.dao;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import com.example.cinema.config.AppClock;

@Repository
public class PaymentAttemptDao {

    private final JdbcTemplate jdbcTemplate;

    public PaymentAttemptDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insertTransaction(long orderId, long memberId, int amount, String mode, Instant requestedAt) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO payment_transactions " +
                            "(order_id, member_id, amount, mode, gateway, status, requested_at) " +
                            "VALUES (?, ?, ?, ?, 'MOCK', 'PROCESSING', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, orderId);
            statement.setLong(2, memberId);
            statement.setInt(3, amount);
            statement.setString(4, mode);
            statement.setTimestamp(5, Timestamp.from(requestedAt));
            return statement;
        }, keyHolder);
        return generatedId(keyHolder);
    }

    public int completeTransaction(
            long transactionId,
            String status,
            String reference,
            String errorMessage) {
        return completeTransaction(transactionId, status, reference, errorMessage, AppClock.nowInstant());
    }

    public int completeTransaction(
            long transactionId,
            String status,
            String reference,
            String errorMessage,
            Instant completedAt) {
        if (transactionId <= 0) {
            return 0;
        }
        // The original attempt can still finish after the stale sweep; a retry cannot claim it.
        return jdbcTemplate.update(
                "UPDATE payment_transactions SET status = ?, reference = ?, error_message = ?, completed_at = ? " +
                        "WHERE id = ? AND (status = 'PROCESSING' " +
                        "OR (status = 'UNKNOWN' AND error_message = 'processing-claim-expired'))",
                status,
                reference,
                errorMessage,
                Timestamp.from(completedAt),
                transactionId);
    }

    public List<String> findBlockingStatusesForUpdate(long orderId) {
        return jdbcTemplate.queryForList(
                "SELECT status FROM payment_transactions WHERE order_id = ? " +
                        "AND status IN ('PROCESSING', 'UNKNOWN', 'REQUIRES_REFUND') FOR UPDATE",
                String.class,
                orderId);
    }

    public int markStaleProcessingUnknown(Instant staleBefore, Instant completedAt) {
        return jdbcTemplate.update(
                "UPDATE payment_transactions SET status = 'UNKNOWN', " +
                        "error_message = 'processing-claim-expired', completed_at = ? " +
                        "WHERE status = 'PROCESSING' AND requested_at <= ?",
                Timestamp.from(completedAt),
                Timestamp.from(staleBefore));
    }

    public int markStaleProcessingUnknownForOrder(long orderId, Instant staleBefore, Instant completedAt) {
        return jdbcTemplate.update(
                "UPDATE payment_transactions SET status = 'UNKNOWN', " +
                        "error_message = 'processing-claim-expired', completed_at = ? " +
                        "WHERE order_id = ? AND status = 'PROCESSING' AND requested_at <= ?",
                Timestamp.from(completedAt),
                orderId,
                Timestamp.from(staleBefore));
    }

    public IdempotencyState findIdempotency(long memberId, long orderId, String key) {
        List<IdempotencyState> rows = jdbcTemplate.query(
                "SELECT status, updated_at FROM payment_idempotency " +
                        "WHERE member_id = ? AND order_id = ? AND idempotency_key = ?",
                (resultSet, rowNum) -> {
                    Timestamp updatedAt = resultSet.getTimestamp("updated_at");
                    return new IdempotencyState(
                            resultSet.getString("status"),
                            updatedAt == null ? null : updatedAt.toInstant());
                },
                memberId,
                orderId,
                key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void insertIdempotency(long memberId, long orderId, String key) {
        jdbcTemplate.update(
                "INSERT INTO payment_idempotency (member_id, order_id, idempotency_key, status) " +
                        "VALUES (?, ?, ?, 'IN_PROGRESS')",
                memberId,
                orderId,
                key);
    }

    public void markIdempotency(long memberId, long orderId, String key, String status) {
        markIdempotency(memberId, orderId, key, status, AppClock.nowInstant());
    }

    public void markIdempotency(
            long memberId,
            long orderId,
            String key,
            String status,
            Instant updatedAt) {
        jdbcTemplate.update(
                "UPDATE payment_idempotency SET status = ?, updated_at = ? " +
                        "WHERE member_id = ? AND order_id = ? AND idempotency_key = ?",
                status,
                Timestamp.from(updatedAt),
                memberId,
                orderId,
                key);
    }

    public boolean hasSucceededIdempotency(long memberId, long orderId, String key) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM payment_idempotency " +
                        "WHERE member_id = ? AND order_id = ? AND idempotency_key = ? AND status = 'SUCCEEDED'",
                Integer.class,
                memberId,
                orderId,
                key);
        return count != null && count.intValue() > 0;
    }

    public void probeIdempotencyTable() {
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_idempotency WHERE 1 = 0", Integer.class);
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

    public record IdempotencyState(String status, Instant updatedAt) {
    }
}
