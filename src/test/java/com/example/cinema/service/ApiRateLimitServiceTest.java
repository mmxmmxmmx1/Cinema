package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.example.cinema.config.AppClock;
import com.example.cinema.exception.RateLimitExceededException;
import com.example.cinema.exception.ServiceUnavailableException;

@DisplayName("API 限流服務測試")
class ApiRateLimitServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");

    @AfterEach
    void resetClock() throws Exception {
        setClock(Clock.system(ZONE));
    }

    @Test
    @DisplayName("在視窗內超過上限時應拒絕請求")
    void shouldRejectWhenExceededLimit() {
        ApiRateLimitService service = new ApiRateLimitService();
        Duration window = Duration.ofMinutes(1);

        assertDoesNotThrow(() -> service.check("order-create", "u1|127.0.0.1", 2, window));
        assertDoesNotThrow(() -> service.check("order-create", "u1|127.0.0.1", 2, window));
        assertThrows(RateLimitExceededException.class,
                () -> service.check("order-create", "u1|127.0.0.1", 2, window));
    }

    @Test
    @DisplayName("資料庫 bucket 在併發下只能放行指定數量")
    void shouldEnforceDatabaseLimitAtomically() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:rate_limit_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                "sa",
                "");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute(
                "CREATE TABLE api_rate_limit_buckets (" +
                        "action VARCHAR(120) NOT NULL, " +
                        "subject VARCHAR(255) NOT NULL, " +
                        "window_seconds BIGINT NOT NULL, " +
                        "window_started_at TIMESTAMP NOT NULL, " +
                        "request_count BIGINT NOT NULL, " +
                        "updated_at TIMESTAMP NOT NULL, " +
                        "PRIMARY KEY (action, subject, window_seconds))");

        ApiRateLimitService service = new ApiRateLimitService();
        service.configurePersistence(jdbcTemplate, new DataSourceTransactionManager(dataSource));
        int requestCount = 20;
        int limit = 5;
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < requestCount; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        service.check("order-pay", "member01|127.0.0.1", limit, Duration.ofMinutes(1));
                        allowed.incrementAndGet();
                    } catch (RateLimitExceededException ex) {
                        rejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(limit, allowed.get());
        assertEquals(requestCount - limit, rejected.get());
        assertEquals(
                limit + 1L,
                jdbcTemplate.queryForObject(
                        "SELECT request_count FROM api_rate_limit_buckets " +
                                "WHERE action = 'order-pay' AND subject = 'member01|127.0.0.1'",
                        Long.class));
    }

    @Test
    @DisplayName("資料庫可用時也應清除過期的記憶體 fallback bucket")
    void shouldAlwaysCleanExpiredMemoryFallbackBuckets() throws Exception {
        Instant initialTime = Instant.parse("2026-08-31T00:00:00Z");
        setClock(Clock.fixed(initialTime, ZONE));
        ApiRateLimitService service = new ApiRateLimitService();
        service.check("password-reset", "member01", 1, Duration.ofMinutes(1));

        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:rate_limit_cleanup_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                "sa",
                "");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute(
                "CREATE TABLE api_rate_limit_buckets (" +
                        "action VARCHAR(120) NOT NULL, " +
                        "subject VARCHAR(255) NOT NULL, " +
                        "window_seconds BIGINT NOT NULL, " +
                        "window_started_at TIMESTAMP NOT NULL, " +
                        "request_count BIGINT NOT NULL, " +
                        "updated_at TIMESTAMP NOT NULL, " +
                        "PRIMARY KEY (action, subject, window_seconds))");
        jdbcTemplate.update(
                "INSERT INTO api_rate_limit_buckets " +
                        "(action, subject, window_seconds, window_started_at, request_count, updated_at) " +
                        "VALUES ('stale-db', 'member01', 60, ?, 1, ?)",
                java.sql.Timestamp.from(initialTime),
                java.sql.Timestamp.from(initialTime));
        service.configurePersistence(jdbcTemplate, new DataSourceTransactionManager(dataSource));

        setClock(Clock.fixed(initialTime.plus(Duration.ofHours(2)), ZONE));
        service.cleanup();

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM api_rate_limit_buckets",
                Integer.class));
        assertEquals(0, inMemoryBucketCount(service));
    }

    @Test
    @DisplayName("已配置資料庫但限流表不可用時應拒絕請求，不得切回記憶體")
    void shouldFailClosedWhenConfiguredDatabaseIsUnavailable() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:rate_limit_unavailable_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                "sa",
                "");
        ApiRateLimitService service = new ApiRateLimitService();
        service.configurePersistence(new JdbcTemplate(dataSource), new DataSourceTransactionManager(dataSource));

        assertThrows(
                ServiceUnavailableException.class,
                () -> service.check("password-reset", "member01", 1, Duration.ofMinutes(1)));
        assertEquals(0, inMemoryBucketCount(service));
    }

    @SuppressWarnings("unchecked")
    private static int inMemoryBucketCount(ApiRateLimitService service) throws Exception {
        Field field = ApiRateLimitService.class.getDeclaredField("buckets");
        field.setAccessible(true);
        return ((Map<String, ?>) field.get(service)).size();
    }

    private static void setClock(Clock clock) throws Exception {
        Field field = AppClock.class.getDeclaredField("clock");
        field.setAccessible(true);
        field.set(null, clock);
    }
}
