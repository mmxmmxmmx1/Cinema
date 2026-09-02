package com.example.cinema.dao;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.example.cinema.model.OrderSideEffectEvent;
import com.example.cinema.model.OrderSideEffectType;

@Repository
public class OrderSideEffectOutboxDao {

    private static final long MAX_RETRY_DELAY_SECONDS = 3600L;

    private final JdbcTemplate jdbcTemplate;

    public OrderSideEffectOutboxDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insertIfAbsent(
            String eventKey,
            OrderSideEffectType eventType,
            long memberId,
            long orderId,
            int amount,
            String detail,
            Instant happenedAt) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO order_side_effect_outbox " +
                            "(event_key, event_type, member_id, order_id, amount, event_detail, happened_at, next_attempt_at) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    eventKey,
                    eventType.name(),
                    memberId,
                    orderId,
                    amount,
                    detail,
                    Timestamp.from(happenedAt),
                    Timestamp.from(happenedAt));
        } catch (DuplicateKeyException ignored) {
            // The event key is the idempotency boundary; return the existing event below.
        }
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM order_side_effect_outbox WHERE event_key = ?",
                Long.class,
                eventKey);
        if (id == null || id.longValue() <= 0) {
            throw new IllegalStateException("無法取得訂單副作用事件編號");
        }
        return id.longValue();
    }

    public List<Long> findDueIds(Instant now, int limit) {
        return jdbcTemplate.queryForList(
                "SELECT id FROM order_side_effect_outbox " +
                        "WHERE processed_at IS NULL AND next_attempt_at <= ? ORDER BY id LIMIT ?",
                Long.class,
                Timestamp.from(now),
                limit);
    }

    public Optional<OrderSideEffectEvent> findPendingByIdForUpdate(long id) {
        List<OrderSideEffectEvent> rows = jdbcTemplate.query(
                "SELECT id, event_key, event_type, member_id, order_id, amount, event_detail, " +
                        "happened_at, attempt_count FROM order_side_effect_outbox " +
                        "WHERE id = ? AND processed_at IS NULL FOR UPDATE",
                (rs, rowNum) -> new OrderSideEffectEvent(
                        rs.getLong("id"),
                        rs.getString("event_key"),
                        OrderSideEffectType.valueOf(rs.getString("event_type")),
                        rs.getLong("member_id"),
                        rs.getLong("order_id"),
                        rs.getInt("amount"),
                        rs.getString("event_detail"),
                        rs.getTimestamp("happened_at").toInstant(),
                        rs.getInt("attempt_count")),
                id);
        return rows.stream().findFirst();
    }

    public int markProcessed(long id, Instant processedAt) {
        return jdbcTemplate.update(
                "UPDATE order_side_effect_outbox SET processed_at = ?, last_error = NULL " +
                        "WHERE id = ? AND processed_at IS NULL",
                Timestamp.from(processedAt),
                id);
    }

    public void markFailedAttempt(long id, String error, Instant failedAt) {
        List<Integer> attempts = jdbcTemplate.queryForList(
                "SELECT attempt_count FROM order_side_effect_outbox " +
                        "WHERE id = ? AND processed_at IS NULL FOR UPDATE",
                Integer.class,
                id);
        if (attempts.isEmpty()) {
            return;
        }
        int currentAttempts = Math.max(0, attempts.get(0));
        int exponent = Math.min(currentAttempts, 9);
        long retryDelaySeconds = Math.min(MAX_RETRY_DELAY_SECONDS, 5L << exponent);
        jdbcTemplate.update(
                "UPDATE order_side_effect_outbox SET attempt_count = ?, next_attempt_at = ?, last_error = ? " +
                        "WHERE id = ? AND processed_at IS NULL",
                currentAttempts + 1,
                Timestamp.from(failedAt.plus(retryDelaySeconds, ChronoUnit.SECONDS)),
                truncate(error, 1000),
                id);
    }

    public int deleteProcessedBefore(Instant cutoff) {
        return jdbcTemplate.update(
                "DELETE FROM order_side_effect_outbox WHERE processed_at IS NOT NULL AND processed_at < ?",
                Timestamp.from(cutoff));
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return "unknown-side-effect-error";
        }
        String safe = value.trim();
        return safe.length() <= maxLength ? safe : safe.substring(0, maxLength);
    }
}
