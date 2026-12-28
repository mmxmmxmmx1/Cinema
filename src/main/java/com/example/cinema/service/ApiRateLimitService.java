package com.example.cinema.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.cinema.config.AppClock;
import com.example.cinema.exception.RateLimitExceededException;
import com.example.cinema.exception.ServiceUnavailableException;

@Service
public class ApiRateLimitService {

    private static final Logger logger = LoggerFactory.getLogger(ApiRateLimitService.class);
    private static final Duration ENTRY_TTL = Duration.ofHours(1);

    private final Map<String, ArrayDeque<Instant>> buckets = new ConcurrentHashMap<>();
    private volatile JdbcTemplate jdbcTemplate;
    private volatile TransactionTemplate dbTransaction;
    private volatile Boolean dbTableAvailable;
    private volatile boolean persistenceConfigured;
    private volatile boolean failClosed = true;

    @Value("${app.security.persistence-fail-closed:true}")
    void setFailClosed(boolean failClosed) {
        this.failClosed = failClosed;
    }

    @Autowired(required = false)
    void configurePersistence(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(5);
        this.dbTransaction = transaction;
        this.persistenceConfigured = true;
    }

    public void check(String action, String subject, int limitPerWindow, Duration window) {
        if (limitPerWindow <= 0 || window == null || window.isNegative() || window.isZero()) {
            return;
        }
        String safeAction = normalize(action, "unknown-action", 120);
        String safeSubject = normalize(subject, "unknown-subject", 255);
        String key = safeAction + "|" + safeSubject;
        Instant now = AppClock.nowInstant();
        long windowSeconds = Math.max(1L, Math.min(Integer.MAX_VALUE, window.toSeconds()));
        Duration normalizedWindow = Duration.ofSeconds(windowSeconds);
        Instant cutoff = now.minus(normalizedWindow);

        if (!persistenceConfigured) {
            checkInMemory(key, limitPerWindow, now, cutoff);
            return;
        }

        if (!isDbStoreAvailable()) {
            if (failClosed) {
                throw rateLimitUnavailable(null);
            }
            checkInMemory(key, limitPerWindow, now, cutoff);
            return;
        }

        try {
            long count = incrementDbBucket(
                    safeAction,
                    safeSubject,
                    windowSeconds,
                    limitPerWindow,
                    now,
                    cutoff);
            if (count > limitPerWindow) {
                throw new RateLimitExceededException("操作過於頻繁，請稍後再試。");
            }
        } catch (RateLimitExceededException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            markDbUnavailable(ex);
            if (!failClosed) {
                checkInMemory(key, limitPerWindow, now, cutoff);
                return;
            }
            throw rateLimitUnavailable(ex);
        }
    }

    private void checkInMemory(String key, int limitPerWindow, Instant now, Instant cutoff) {
        ArrayDeque<Instant> queue = buckets.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (queue) {
            while (!queue.isEmpty() && queue.peekFirst().isBefore(cutoff)) {
                queue.pollFirst();
            }
            if (queue.size() >= limitPerWindow) {
                throw new RateLimitExceededException("操作過於頻繁，請稍後再試。");
            }
            queue.addLast(now);
        }
    }

    private long incrementDbBucket(
            String action,
            String subject,
            long windowSeconds,
            int limitPerWindow,
            Instant now,
            Instant cutoff) {
        JdbcTemplate jdbc = this.jdbcTemplate;
        TransactionTemplate transaction = this.dbTransaction;
        if (jdbc == null || transaction == null) {
            throw new IllegalStateException("Rate-limit persistence is not configured");
        }
        Long result = transaction.execute(status -> {
            jdbc.update(
                    "INSERT INTO api_rate_limit_buckets " +
                            "(action, subject, window_seconds, window_started_at, request_count, updated_at) " +
                            "VALUES (?, ?, ?, ?, 0, ?) " +
                            "ON DUPLICATE KEY UPDATE updated_at = updated_at",
                    action,
                    subject,
                    windowSeconds,
                    toTimestamp(now),
                    toTimestamp(now));

            BucketState current = jdbc.queryForObject(
                    "SELECT window_started_at, request_count FROM api_rate_limit_buckets " +
                            "WHERE action = ? AND subject = ? AND window_seconds = ? FOR UPDATE",
                    (rs, rowNum) -> new BucketState(
                            rs.getTimestamp("window_started_at").toInstant(),
                            rs.getLong("request_count")),
                    action,
                    subject,
                    windowSeconds);
            if (current == null) {
                throw new IllegalStateException("Rate-limit bucket was not created");
            }

            boolean expired = !current.windowStartedAt().isAfter(cutoff);
            Instant windowStartedAt = expired ? now : current.windowStartedAt();
            long maxStoredCount = (long) limitPerWindow + 1L;
            long nextCount = expired ? 1L : Math.min(maxStoredCount, current.requestCount() + 1L);
            jdbc.update(
                    "UPDATE api_rate_limit_buckets " +
                            "SET window_started_at = ?, request_count = ?, updated_at = ? " +
                            "WHERE action = ? AND subject = ? AND window_seconds = ?",
                    toTimestamp(windowStartedAt),
                    nextCount,
                    toTimestamp(now),
                    action,
                    subject,
                    windowSeconds);
            return nextCount;
        });
        if (result == null) {
            throw new IllegalStateException("Rate-limit transaction returned no result");
        }
        return result.longValue();
    }

    private boolean isDbStoreAvailable() {
        JdbcTemplate jdbc = this.jdbcTemplate;
        if (jdbc == null || dbTransaction == null) {
            return false;
        }
        Boolean ready = dbTableAvailable;
        if (Boolean.TRUE.equals(ready)) {
            return true;
        }
        synchronized (this) {
            if (Boolean.TRUE.equals(dbTableAvailable)) {
                return true;
            }
            try {
                jdbc.queryForObject("SELECT COUNT(*) FROM api_rate_limit_buckets WHERE 1 = 0", Integer.class);
                dbTableAvailable = true;
                return true;
            } catch (RuntimeException ex) {
                logger.debug("api_rate_limit_buckets 尚未就緒，改用記憶體限流。", ex);
                dbTableAvailable = false;
                return false;
            }
        }
    }

    private void markDbUnavailable(RuntimeException ex) {
        logger.debug("API 限流持久化查詢失敗，暫停請求：{}", ex.getMessage());
        dbTableAvailable = false;
    }

    private ServiceUnavailableException rateLimitUnavailable(RuntimeException cause) {
        return cause == null
                ? new ServiceUnavailableException("限流服務暫時無法使用，請稍後再試。")
                : new ServiceUnavailableException("限流服務暫時無法使用，請稍後再試。", cause);
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    @Scheduled(fixedDelayString = "${app.rate-limit.cleanup-ms:300000}")
    void cleanup() {
        if (isDbStoreAvailable()) {
            try {
                jdbcTemplate.update(
                        "DELETE FROM api_rate_limit_buckets WHERE updated_at < ?",
                        toTimestamp(AppClock.nowInstant().minus(ENTRY_TTL)));
            } catch (RuntimeException ex) {
                markDbUnavailable(ex);
            }
        }

        Instant now = AppClock.nowInstant();
        Instant staleCutoff = now.minus(ENTRY_TTL);
        buckets.entrySet().removeIf(entry -> {
            ArrayDeque<Instant> queue = entry.getValue();
            if (queue == null) {
                return true;
            }
            synchronized (queue) {
                while (!queue.isEmpty() && queue.peekFirst().isBefore(staleCutoff)) {
                    queue.pollFirst();
                }
                return queue.isEmpty();
            }
        });
    }

    private static String normalize(String raw, String fallback, int maxLength) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return fallback;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private record BucketState(Instant windowStartedAt, long requestCount) {
    }
}
