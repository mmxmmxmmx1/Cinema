package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.cinema.config.AppClock;
import com.example.cinema.service.MovieService;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("場次管理整合測試")
class ShowtimeAdminIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MovieService movieService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setupSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS showtime_overrides");
        jdbcTemplate.execute("DROP TABLE IF EXISTS movie_showtimes");
        jdbcTemplate.execute("DROP TABLE IF EXISTS cinema_schedule_lock");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_tickets");
        jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS member_orders (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "member_id BIGINT NOT NULL, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "show_date DATE NULL, " +
                        "show_start_at TIMESTAMP NULL, " +
                        "duration_minutes INT NOT NULL DEFAULT 0, " +
                        "auditorium VARCHAR(100) NOT NULL, " +
                        "total_qty INT NOT NULL, " +
                        "unit_price INT NOT NULL DEFAULT 300, " +
                        "total_price INT NOT NULL DEFAULT 300, " +
                        "status VARCHAR(20) NOT NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.update("DELETE FROM member_orders WHERE movie_id = ?", "mv-01");
        jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS movie_catalog (" +
                        "movie_id VARCHAR(50) PRIMARY KEY, " +
                        "title VARCHAR(120) NOT NULL, " +
                        "subtitle VARCHAR(120), " +
                        "poster_url VARCHAR(500), " +
                        "carousel_image_url VARCHAR(500), " +
                        "description VARCHAR(1000), " +
                        "enabled TINYINT NOT NULL DEFAULT 1, " +
                        "sort_order INT NOT NULL DEFAULT 0)");
        int movieUpdated = jdbcTemplate.update(
                "UPDATE movie_catalog SET title = ?, subtitle = '', poster_url = ?, carousel_image_url = ?, " +
                        "description = '', enabled = 1, sort_order = 10 WHERE movie_id = ?",
                "測試電影",
                "/images/test-poster.webp",
                "/images/test-carousel.webp",
                "mv-01");
        if (movieUpdated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO movie_catalog " +
                            "(movie_id, title, subtitle, poster_url, carousel_image_url, description, enabled, sort_order) " +
                            "VALUES (?, ?, '', ?, ?, '', 1, 10)",
                    "mv-01",
                    "測試電影",
                    "/images/test-poster.webp",
                    "/images/test-carousel.webp");
        }
        int secondMovieUpdated = jdbcTemplate.update(
                "UPDATE movie_catalog SET title = ?, subtitle = '', poster_url = ?, carousel_image_url = ?, " +
                        "description = '', enabled = 1, sort_order = 20 WHERE movie_id = ?",
                "第二部測試電影",
                "/images/test-poster.webp",
                "/images/test-carousel.webp",
                "mv-02");
        if (secondMovieUpdated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO movie_catalog " +
                            "(movie_id, title, subtitle, poster_url, carousel_image_url, description, enabled, sort_order) " +
                            "VALUES (?, ?, '', ?, ?, '', 1, 20)",
                    "mv-02",
                    "第二部測試電影",
                    "/images/test-poster.webp",
                    "/images/test-carousel.webp");
        }
        jdbcTemplate.execute(
                "CREATE TABLE cinema_schedule_lock (lock_id TINYINT PRIMARY KEY)");
        jdbcTemplate.update("INSERT INTO cinema_schedule_lock (lock_id) VALUES (1)");
        jdbcTemplate.execute(
                "CREATE TABLE movie_showtimes (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "start_time VARCHAR(5) NOT NULL, " +
                        "duration_minutes INT NOT NULL, " +
                        "auditorium VARCHAR(100) NOT NULL, " +
                        "enabled TINYINT NOT NULL DEFAULT 1, " +
                        "sort_order INT NOT NULL DEFAULT 0, " +
                        "UNIQUE (movie_id, showtime_id))");
        jdbcTemplate.update(
                "INSERT INTO movie_showtimes " +
                        "(movie_id, showtime_id, start_time, duration_minutes, auditorium, enabled, sort_order) " +
                        "VALUES ('mv-01', 'mv-01-st1', '09:30', 166, '1號廳', 1, 10)");
        jdbcTemplate.execute(
                "CREATE TABLE showtime_overrides (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "start_time VARCHAR(5) NOT NULL, " +
                        "duration_minutes INT NOT NULL, " +
                        "auditorium VARCHAR(100) NOT NULL, " +
                        "enabled TINYINT(1) NOT NULL DEFAULT 1, " +
                        "updated_by VARCHAR(100) NOT NULL DEFAULT 'system', " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (movie_id, showtime_id))");
        jdbcTemplate.execute(
                "CREATE TABLE member_tickets (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "show_start_at TIMESTAMP NOT NULL)");
    }

    @Test
    @DisplayName("管理員應可新增與停用場次")
    void shouldSaveAndDisableShowtime() {
        movieService.saveShowtimeOverride("mv-01", "mv-01-st99", "22:10", 130, "2號廳", "admin01");
        assertTrue(movieService.listConfiguredShowtimes("mv-01").stream()
                .anyMatch(s -> "mv-01-st99".equals(s.getId())));

        movieService.disableShowtime("mv-01", "mv-01-st99", "admin01");
        assertFalse(movieService.listConfiguredShowtimes("mv-01").stream()
                .anyMatch(s -> "mv-01-st99".equals(s.getId())));
    }

    @Test
    @DisplayName("同一影廳的場次時間不得重疊")
    void shouldRejectOverlappingShowtimeInSameAuditorium() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> movieService.saveShowtimeOverride(
                        "mv-02", "mv-02-st99", "10:00", 120, "1號廳", "admin01"));

        assertTrue(error.getMessage().contains("時間重疊"));
    }

    @Test
    @DisplayName("不同影廳即使時間相同仍可建立場次")
    void shouldAllowSameTimeInDifferentAuditorium() {
        movieService.saveShowtimeOverride(
                "mv-02", "mv-02-st99", "10:00", 120, "2號廳", "admin01");

        assertTrue(movieService.listConfiguredShowtimes("mv-02").stream()
                .anyMatch(showtime -> "mv-02-st99".equals(showtime.getId())));
    }

    @Test
    @DisplayName("另一位管理員等到鎖後，必須看到剛提交的場次")
    void shouldRejectOverlappingShowtimeAfterConcurrentCommit() throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<IllegalArgumentException> competing = transaction.execute(status -> {
                jdbcTemplate.queryForList("SELECT lock_id FROM cinema_schedule_lock WHERE lock_id = 1 FOR UPDATE");
                CountDownLatch started = new CountDownLatch(1);
                Future<IllegalArgumentException> second = executor.submit(() -> {
                    started.countDown();
                    try {
                        movieService.saveShowtimeOverride("mv-02", "second", "08:15", 30, "3號廳", "admin02");
                        return null;
                    } catch (IllegalArgumentException ex) {
                        return ex;
                    }
                });
                await(started);
                assertThrows(TimeoutException.class, () -> second.get(150, TimeUnit.MILLISECONDS));
                movieService.saveShowtimeOverride("mv-01", "first", "08:05", 30, "3號廳", "admin01");
                return second;
            });

            IllegalArgumentException error = competing.get(3, TimeUnit.SECONDS);
            assertTrue(error != null && error.getMessage().contains("時間重疊"));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM showtime_overrides WHERE showtime_id IN ('first', 'second')", Integer.class));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("已有未來鎖位的場次不得改時間或停用")
    void shouldRejectEditingOrDisablingShowtimeWithActiveTickets() {
        jdbcTemplate.update(
                "INSERT INTO member_tickets (movie_id, showtime_id, show_start_at) VALUES (?, ?, ?)",
                "mv-01",
                "mv-01-st1",
                Timestamp.from(Instant.now().plusSeconds(86_400)));

        assertThrows(
                IllegalStateException.class,
                () -> movieService.saveShowtimeOverride(
                        "mv-01", "mv-01-st1", "10:30", 120, "1號廳", "admin01"));
        assertThrows(
                IllegalStateException.class,
                () -> movieService.disableShowtime("mv-01", "mv-01-st1", "admin01"));
    }

    @ParameterizedTest(name = "{0} 訂單應阻擋電影下架")
    @ValueSource(strings = { "PENDING", "FAILED", "PAID" })
    @DisplayName("未來有效訂單不得因整部電影下架而被隱藏")
    void shouldRejectDisablingMovieWithFutureActiveOrder(String status) {
        insertOrder(status, AppClock.nowInstant().plusSeconds(86_400));

        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> movieService.setMovieEnabled("mv-01", false, "admin01"));

        assertTrue(error.getMessage().contains("未來有效訂單或鎖位"));
        assertEquals(1, movieEnabled("mv-01"));
    }

    @Test
    @DisplayName("未來鎖位即使缺少訂單資料也不得下架整部電影")
    void shouldRejectDisablingMovieWithFutureSeatHold() {
        jdbcTemplate.update(
                "INSERT INTO member_tickets (movie_id, showtime_id, show_start_at) VALUES (?, ?, ?)",
                "mv-01",
                "mv-01-st1",
                Timestamp.from(AppClock.nowInstant().plusSeconds(86_400)));

        assertThrows(
                IllegalStateException.class,
                () -> movieService.setMovieEnabled("mv-01", false, "admin01"));
        assertEquals(1, movieEnabled("mv-01"));
    }

    @Test
    @DisplayName("電影編輯表單不得繞過未來訂單下架保護")
    void shouldRejectSavingDisabledMovieWithFutureOrder() {
        insertOrder("PENDING", AppClock.nowInstant().plusSeconds(86_400));

        assertThrows(
                IllegalStateException.class,
                () -> movieService.saveMovieCatalog(
                        "mv-01",
                        "測試電影",
                        "",
                        "/images/test-poster.webp",
                        "/images/test-carousel.webp",
                        "",
                        10,
                        false,
                        "admin01"));
        assertEquals(1, movieEnabled("mv-01"));
    }

    @Test
    @DisplayName("只有取消、逾時或已開演訂單時應允許下架電影")
    void shouldAllowDisablingMovieWithoutFutureActiveCommitments() {
        Instant now = AppClock.nowInstant();
        insertOrder("CANCELLED", now.plusSeconds(86_400));
        insertOrder("EXPIRED", now.plusSeconds(86_400));
        insertOrder("PAID", now.minusSeconds(60));

        movieService.setMovieEnabled("mv-01", false, "admin01");

        assertEquals(0, movieEnabled("mv-01"));
    }

    @Test
    @DisplayName("有效訂單不得阻止重新上架電影")
    void shouldAllowEnablingMovieWithFutureOrder() {
        jdbcTemplate.update("UPDATE movie_catalog SET enabled = 0 WHERE movie_id = ?", "mv-01");
        insertOrder("PENDING", AppClock.nowInstant().plusSeconds(86_400));

        movieService.setMovieEnabled("mv-01", true, "admin01");

        assertEquals(1, movieEnabled("mv-01"));
    }

    @Test
    @DisplayName("建單與電影下架併發時不得讓下架穿透新訂單")
    void shouldSerializeOrderCreationAndMovieDisabling() throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch movieLocked = new CountDownLatch(1);
        CountDownLatch allowOrderCommit = new CountDownLatch(1);
        Future<Void> orderFuture = executor.submit(() -> {
            transaction.executeWithoutResult(status -> {
                movieService.assertMovieEnabledForOrder("mv-01");
                movieLocked.countDown();
                await(allowOrderCommit);
                insertOrder("PENDING", AppClock.nowInstant().plusSeconds(86_400));
            });
            return null;
        });

        try {
            assertTrue(movieLocked.await(2, TimeUnit.SECONDS));
            Future<IllegalStateException> disableFuture = executor.submit(() -> {
                try {
                    movieService.setMovieEnabled("mv-01", false, "admin01");
                    return null;
                } catch (IllegalStateException ex) {
                    return ex;
                }
            });

            assertThrows(TimeoutException.class, () -> disableFuture.get(150, TimeUnit.MILLISECONDS));
            allowOrderCommit.countDown();
            orderFuture.get(2, TimeUnit.SECONDS);

            IllegalStateException error = disableFuture.get(2, TimeUnit.SECONDS);
            assertTrue(error != null && error.getMessage().contains("未來有效訂單或鎖位"));
            assertEquals(1, movieEnabled("mv-01"));
        } finally {
            allowOrderCommit.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("建單與場次修改併發時不得讓修改穿透新鎖位")
    void shouldSerializeOrderCreationAndShowtimeEditing() throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch movieLocked = new CountDownLatch(1);
        CountDownLatch allowOrderCommit = new CountDownLatch(1);
        Instant showStartAt = AppClock.nowInstant().plusSeconds(86_400);
        Future<Void> orderFuture = executor.submit(() -> {
            transaction.executeWithoutResult(status -> {
                movieService.assertMovieEnabledForOrder("mv-01");
                movieLocked.countDown();
                await(allowOrderCommit);
                jdbcTemplate.update(
                        "INSERT INTO member_tickets (movie_id, showtime_id, show_start_at) VALUES (?, ?, ?)",
                        "mv-01",
                        "mv-01-st1",
                        Timestamp.from(showStartAt));
            });
            return null;
        });

        try {
            assertTrue(movieLocked.await(2, TimeUnit.SECONDS));
            Future<RuntimeException> editFuture = executor.submit(() -> {
                try {
                    movieService.saveShowtimeOverride(
                            "mv-01", "mv-01-st1", "10:30", 120, "1號廳", "admin01");
                    return null;
                } catch (RuntimeException ex) {
                    return ex;
                }
            });

            assertThrows(TimeoutException.class, () -> editFuture.get(150, TimeUnit.MILLISECONDS));
            allowOrderCommit.countDown();
            orderFuture.get(2, TimeUnit.SECONDS);

            RuntimeException error = editFuture.get(2, TimeUnit.SECONDS);
            assertTrue(error != null && error.getMessage().contains("有效訂單或鎖位"));
            assertEquals("09:30", movieService.getShowtime("mv-01", "mv-01-st1").orElseThrow().getStartTime());
        } finally {
            allowOrderCommit.countDown();
            executor.shutdownNow();
        }
    }

    private void insertOrder(String status, Instant showStartAt) {
        jdbcTemplate.update(
                "INSERT INTO member_orders " +
                        "(member_id, movie_id, showtime_id, show_date, show_start_at, auditorium, " +
                        "total_qty, unit_price, total_price, status, created_at) " +
                        "VALUES (1, ?, ?, ?, ?, '1號廳', 1, 300, 300, ?, ?)",
                "mv-01",
                "mv-01-st1",
                Date.valueOf(showStartAt.atZone(AppClock.zoneId()).toLocalDate()),
                Timestamp.from(showStartAt),
                status,
                Timestamp.from(AppClock.nowInstant()));
    }

    private int movieEnabled(String movieId) {
        Integer enabled = jdbcTemplate.queryForObject(
                "SELECT enabled FROM movie_catalog WHERE movie_id = ?",
                Integer.class,
                movieId);
        return enabled == null ? -1 : enabled.intValue();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待測試同步逾時");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待測試同步時被中斷", ex);
        }
    }
}
