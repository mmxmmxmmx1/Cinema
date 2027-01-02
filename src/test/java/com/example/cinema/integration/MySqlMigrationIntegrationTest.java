package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.cinema.CinemaApplication;
import com.example.cinema.config.AppClock;
import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.exception.RateLimitExceededException;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.service.ApiRateLimitService;
import com.example.cinema.service.MemberLoyaltyService;
import com.example.cinema.service.MemberOrderService;
import com.example.cinema.service.MovieService;
import com.example.cinema.service.OrderMaintenanceService;
import com.example.cinema.service.OrderPaymentService;
import com.example.cinema.service.PaymentMode;

@EnabledIfSystemProperty(named = "mysql.integration", matches = "true")
@DisplayName("MySQL migration 整合測試")
class MySqlMigrationIntegrationTest {

    private static final String EXPECTED_VERSION = "49";

    @Test
    @DisplayName("應在 MySQL 完整遷移並驗證場次、付款與點數一致性")
    void shouldMigrateAndEnforceOrderReservationForeignKeys() throws Exception {
        String url = requiredEnvironment("MYSQL_TEST_URL");
        String username = requiredEnvironment("MYSQL_TEST_USERNAME");
        String password = requiredEnvironment("MYSQL_TEST_PASSWORD");
        String[] locations = migrationLocations();

        Flyway throughVersion44 = Flyway.configure()
                .dataSource(url, username, password)
                .locations(locations)
                .initSql("SET SESSION collation_connection = 'utf8mb4_unicode_ci'")
                .cleanDisabled(true)
                .target(MigrationVersion.fromVersion("44"))
                .load();
        MigrateResult version44Migration = throughVersion44.migrate();
        assertTrue(version44Migration.success, "V44 migration 必須成功");

        UpgradeFixture upgradeFixture;
        long blockingOrderId;
        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            assertEquals("44", currentVersion(connection));
            upgradeFixture = insertUpgradeFixture(connection);
            insertLegacyResetToken(connection, upgradeFixture.memberId(), "LEGACY1234");
            blockingOrderId = insertOrder(
                    connection,
                    upgradeFixture.memberId(),
                    "mv-01",
                    "mv-01-st1");
        }

        Flyway flyway = Flyway.configure()
                .dataSource(url, username, password)
                .locations(locations)
                .initSql("SET SESSION collation_connection = 'utf8mb4_unicode_ci'")
                .cleanDisabled(true)
                .load();

        assertThrows(
                FlywayException.class,
                flyway::migrate,
                "有未來或未定時間的有效訂單時，V46 不得重寫預設時刻表");
        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            deleteOrder(connection, blockingOrderId);
        }
        flyway.repair();

        MigrateResult firstMigration = flyway.migrate();
        assertTrue(firstMigration.success, "第一次 migration 必須成功");
        flyway.validate();

        MigrateResult secondMigration = flyway.migrate();
        assertEquals(0, secondMigration.migrationsExecuted, "第二次 migration 不應重複套用版本");

        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            assertEquals(EXPECTED_VERSION, currentVersion(connection));
            assertEquals(1, countByOrder(connection, "member_tickets", upgradeFixture.orderId()));
            assertEquals(1, countByOrder(
                    connection,
                    "member_screening_quota_slots",
                    upgradeFixture.orderId()));
            assertCompositeCascadeForeignKey(
                    connection,
                    "member_tickets",
                    "fk_member_tickets_order_member");
            assertCompositeCascadeForeignKey(
                    connection,
                    "member_screening_quota_slots",
                    "fk_screening_quota_order_member");
            assertEquals(sha256("LEGACY1234"), storedResetToken(connection, upgradeFixture.memberId()));
            assertCredentialVersionColumn(connection);
            assertSeatUniqueIndexIncludesMovie(connection);
            assertDefaultScheduleHasNoOverlap(connection);
            assertSeatIdentityIsScopedByMovie(connection);
            assertOwnerMismatchIsRejectedAndOrderDeleteCascades(connection);
            deleteMember(connection, upgradeFixture.memberId());
        }

        assertRateLimitIsAtomicAcrossIndependentServices(url, username, password);
        assertWorkflowIntegrityOnMysql(url, username, password);
    }

    private static void assertWorkflowIntegrityOnMysql(String url, String username, String password) throws Exception {
        try (var context = new SpringApplicationBuilder(CinemaApplication.class)
                .web(WebApplicationType.SERVLET)
                .run("--spring.config.location=classpath:/application.properties",
                        "--spring.config.import=optional:classpath:/unused-mysql-test-config.properties",
                        "--spring.profiles.active=prod", "--spring.devtools.restart.enabled=false",
                        "--spring.flyway.enabled=false", "--springdoc.api-docs.enabled=false",
                        "--server.port=-1",
                        "--DB_URL=" + url, "--DB_USERNAME=" + username, "--DB_PASSWORD=" + password,
                        "--app.order.expire-check-ms=3600000", "--app.order-side-effect.process-ms=3600000")) {
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            MovieService movies = context.getBean(MovieService.class);
            assertSerializedShowtimeEdits(jdbc, tx, movies);
            assertStalledPaymentRetainsSeat(jdbc, movies, context.getBean(MemberOrderService.class),
                    context.getBean(OrderPaymentService.class), context.getBean(OrderMaintenanceService.class),
                    context.getBean(MemberOrderDao.class), context.getBean(OrderReservationDao.class));
            assertPointRecalculationIncludesConcurrentRedemption(jdbc, tx, context.getBean(MemberLoyaltyService.class));
        }
    }

    private static void assertSerializedShowtimeEdits(JdbcTemplate jdbc, TransactionTemplate tx, MovieService movies)
            throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<IllegalArgumentException> waiting = tx.execute(status -> {
                jdbc.queryForList("SELECT lock_id FROM cinema_schedule_lock WHERE lock_id = 1 FOR UPDATE");
                CountDownLatch started = new CountDownLatch(1);
                Future<IllegalArgumentException> second = executor.submit(() -> {
                    started.countDown();
                    try {
                        movies.saveShowtimeOverride("mv-02", "mysql-race-b", "08:15", 30, "3號廳", "admin02");
                        return null;
                    } catch (IllegalArgumentException ex) {
                        return ex;
                    }
                });
                await(started);
                assertThrows(TimeoutException.class, () -> second.get(300, TimeUnit.MILLISECONDS));
                movies.saveShowtimeOverride("mv-01", "mysql-race-a", "08:05", 30, "3號廳", "admin01");
                return second;
            });
            var error = waiting.get(5, TimeUnit.SECONDS);
            assertNotNull(error);
            assertTrue(error.getMessage().contains("時間重疊"));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM showtime_overrides WHERE showtime_id LIKE 'mysql-race-%'", Integer.class));
        } finally {
            executor.shutdownNow();
            jdbc.update("DELETE FROM showtime_overrides WHERE showtime_id LIKE 'mysql-race-%'");
        }
    }

    private static void assertStalledPaymentRetainsSeat(
            JdbcTemplate jdbc, MovieService movies, MemberOrderService orders, OrderPaymentService payments,
            OrderMaintenanceService maintenance, MemberOrderDao orderDao, OrderReservationDao reservationDao) {
        String member = "mysql-stalled-payment";
        jdbc.update("INSERT INTO members (nickname, password) VALUES (?, 'test-only')", member);
        try {
            long memberId = jdbc.queryForObject("SELECT id FROM members WHERE nickname = ?", Long.class, member);
            var details = movies.getShowtimeDetails("mv-01", "mv-01-st1");
            Instant startsAt = movies.resolveShowStartInstant(details.getShowtime());
            LocalDate showDate = startsAt.atZone(AppClock.zoneId()).toLocalDate();
            long orderId = orderDao.insert(memberId, "mv-01", "mv-01-st1", showDate, startsAt,
                    166, "1號廳", 1, 300, 300);
            reservationDao.insertSeatHold(orderId, memberId, "mv-01", "mv-01-st1", showDate, startsAt, "1號廳", "B03");
            Timestamp old = Timestamp.from(AppClock.nowInstant().minus(30, ChronoUnit.MINUTES));
            jdbc.update("UPDATE member_orders SET created_at = ? WHERE id = ?", old, orderId);
            jdbc.update("INSERT INTO payment_transactions (order_id, member_id, amount, mode, gateway, status, requested_at) " +
                    "VALUES (?, ?, 300, 'SUCCESS', 'MOCK', 'PROCESSING', ?)", orderId, memberId, old);

            var retry = assertThrows(TicketPurchaseRuleViolationException.class,
                    () -> orders.payOrder(member, orderId, PaymentMode.SUCCESS, "mysql-retry"));
            assertTrue(retry.getMessage().contains("避免重複扣款"));
            String attemptStatus = "SELECT status FROM payment_transactions WHERE order_id = ?";
            assertEquals("UNKNOWN", jdbc.queryForObject(attemptStatus, String.class, orderId));
            jdbc.update("UPDATE payment_transactions SET status = 'PROCESSING' WHERE order_id = ?", orderId);
            payments.recoverStalePaymentAttempts();
            assertEquals("UNKNOWN", jdbc.queryForObject(attemptStatus, String.class, orderId));
            maintenance.expireTimedOutPendingOrders();
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM member_orders WHERE id = ?", String.class, orderId));
            assertTrue(movies.getSeatLayout("mv-01", "mv-01-st1").getSeats().stream()
                    .anyMatch(seat -> "B03".equals(seat.getSeatId()) && seat.isReserved()));
        } finally {
            jdbc.update("DELETE FROM members WHERE nickname = ?", member);
        }
    }

    private static void assertPointRecalculationIncludesConcurrentRedemption(
            JdbcTemplate jdbc, TransactionTemplate tx, MemberLoyaltyService loyalty) throws Exception {
        String member = "mysql-points-recalculation";
        jdbc.update("INSERT INTO members (nickname, password) VALUES (?, 'test-only')", member);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            long memberId = jdbc.queryForObject("SELECT id FROM members WHERE nickname = ?", Long.class, member);
            loyalty.awardPaidOrder(memberId, 1, 1000, AppClock.nowInstant());
            Future<Integer> recalculation = tx.execute(status -> {
                jdbc.queryForList("SELECT points_balance FROM member_point_balance WHERE member_id = ? FOR UPDATE", memberId);
                CountDownLatch started = new CountDownLatch(1);
                Future<Integer> pending = executor.submit(() -> {
                    started.countDown();
                    return loyalty.recalculateAllMemberPointBalances();
                });
                await(started);
                assertThrows(TimeoutException.class, () -> pending.get(300, TimeUnit.MILLISECONDS));
                assertEquals(50, loyalty.redeem(member, "POPCORN_S"));
                return pending;
            });
            assertTrue(recalculation.get(5, TimeUnit.SECONDS) >= 1);
            assertEquals(50, loyalty.currentPoints(member));
            assertEquals(50, jdbc.queryForObject(
                    "SELECT SUM(points_delta) FROM member_point_ledger WHERE member_id = ?", Integer.class, memberId));
        } finally {
            executor.shutdownNow();
            jdbc.update("DELETE FROM members WHERE nickname = ?", member);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "等待測試執行緒逾時");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private static void assertRateLimitIsAtomicAcrossIndependentServices(
            String url,
            String username,
            String password) throws Exception {
        DriverManagerDataSource firstDataSource = new DriverManagerDataSource(url, username, password);
        DriverManagerDataSource secondDataSource = new DriverManagerDataSource(url, username, password);
        JdbcTemplate firstJdbc = new JdbcTemplate(firstDataSource);
        JdbcTemplate secondJdbc = new JdbcTemplate(secondDataSource);
        ApiRateLimitService firstService = new ApiRateLimitService();
        ApiRateLimitService secondService = new ApiRateLimitService();
        ReflectionTestUtils.invokeMethod(
                firstService,
                "configurePersistence",
                firstJdbc,
                new DataSourceTransactionManager(firstDataSource));
        ReflectionTestUtils.invokeMethod(
                secondService,
                "configurePersistence",
                secondJdbc,
                new DataSourceTransactionManager(secondDataSource));

        String action = "mysql-multi-node-" + UUID.randomUUID();
        String subject = "member01|127.0.0.1";
        int requestCount = 24;
        int limit = 7;
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < requestCount; i++) {
                ApiRateLimitService service = i % 2 == 0 ? firstService : secondService;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        service.check(action, subject, limit, Duration.ofMinutes(1));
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

            assertEquals(limit, allowed.get());
            assertEquals(requestCount - limit, rejected.get());
            assertEquals(
                    limit + 1L,
                    firstJdbc.queryForObject(
                            "SELECT request_count FROM api_rate_limit_buckets " +
                                    "WHERE action = ? AND subject = ? AND window_seconds = 60",
                            Long.class,
                            action,
                            subject));
        } finally {
            executor.shutdownNow();
            firstJdbc.update(
                    "DELETE FROM api_rate_limit_buckets WHERE action = ? AND subject = ?",
                    action,
                    subject);
        }
    }

    private static String currentVersion(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT version FROM flyway_schema_history " +
                        "WHERE success = 1 AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1");
                ResultSet resultSet = statement.executeQuery()) {
            assertTrue(resultSet.next(), "Flyway 應至少有一筆成功 migration");
            return resultSet.getString(1);
        }
    }

    private static void assertCompositeCascadeForeignKey(
            Connection connection,
            String tableName,
            String constraintName) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT delete_rule FROM information_schema.referential_constraints " +
                        "WHERE constraint_schema = DATABASE() AND table_name = ? AND constraint_name = ?")) {
            statement.setString(1, tableName);
            statement.setString(2, constraintName);
            try (ResultSet resultSet = statement.executeQuery()) {
                assertTrue(resultSet.next(), constraintName + " 應存在");
                assertEquals("CASCADE", resultSet.getString("delete_rule"));
            }
        }

        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT column_name, referenced_column_name, ordinal_position " +
                        "FROM information_schema.key_column_usage " +
                        "WHERE constraint_schema = DATABASE() AND table_name = ? AND constraint_name = ? " +
                        "ORDER BY ordinal_position")) {
            statement.setString(1, tableName);
            statement.setString(2, constraintName);
            try (ResultSet resultSet = statement.executeQuery()) {
                assertTrue(resultSet.next());
                assertEquals("order_id", resultSet.getString("column_name"));
                assertEquals("id", resultSet.getString("referenced_column_name"));
                assertEquals(1, resultSet.getInt("ordinal_position"));

                assertTrue(resultSet.next());
                assertEquals("member_id", resultSet.getString("column_name"));
                assertEquals("member_id", resultSet.getString("referenced_column_name"));
                assertEquals(2, resultSet.getInt("ordinal_position"));
                assertTrue(!resultSet.next(), "複合外鍵只能包含 order_id 與 member_id");
            }
        }
    }

    private static void assertCredentialVersionColumn(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT column_name, column_default, is_nullable "
                        + "FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'members' "
                        + "AND column_name = 'credential_version'")) {
            try (ResultSet resultSet = statement.executeQuery()) {
                assertTrue(resultSet.next(), "members.credential_version 應存在");
                assertEquals("0", resultSet.getString("column_default"));
                assertEquals("NO", resultSet.getString("is_nullable"));
            }
        }
    }

    private static void assertSeatUniqueIndexIncludesMovie(Connection connection) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT column_name FROM information_schema.statistics " +
                        "WHERE table_schema = DATABASE() AND table_name = 'member_tickets' " +
                        "AND index_name = 'uk_member_tickets_movie_showstart_showtime_seat' " +
                        "ORDER BY seq_in_index");
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                columns.add(resultSet.getString(1));
            }
        }
        assertEquals(List.of("movie_id", "show_start_at", "showtime_id", "seat_id"), columns);
    }

    private static void assertDefaultScheduleHasNoOverlap(Connection connection) throws SQLException {
        record ScheduleRow(String movieId, String showtimeId, int startMinute, int duration, String auditorium) {
        }
        List<ScheduleRow> rows = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT movie_id, showtime_id, start_time, duration_minutes, auditorium " +
                        "FROM movie_showtimes WHERE enabled = 1 AND movie_id REGEXP '^mv-(0[1-9]|10)$'");
                ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                LocalTime start = LocalTime.parse(resultSet.getString("start_time"));
                int minute = start.getHour() * 60 + start.getMinute();
                if (start.isBefore(LocalTime.of(5, 0))) {
                    minute += 24 * 60;
                }
                rows.add(new ScheduleRow(
                        resultSet.getString("movie_id"),
                        resultSet.getString("showtime_id"),
                        minute,
                        resultSet.getInt("duration_minutes"),
                        resultSet.getString("auditorium")));
            }
        }
        assertEquals(16, rows.size(), "預設三廳排程應保留 16 個不重疊場次");
        for (int i = 0; i < rows.size(); i++) {
            for (int j = i + 1; j < rows.size(); j++) {
                ScheduleRow first = rows.get(i);
                ScheduleRow second = rows.get(j);
                boolean overlap = first.auditorium().equals(second.auditorium())
                        && first.startMinute() < second.startMinute() + second.duration()
                        && second.startMinute() < first.startMinute() + first.duration();
                assertTrue(
                        !overlap,
                        first.movieId() + "/" + first.showtimeId() + " overlaps "
                                + second.movieId() + "/" + second.showtimeId());
            }
        }
    }

    private static void assertSeatIdentityIsScopedByMovie(Connection connection) throws Exception {
        connection.setAutoCommit(false);
        try {
            String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            long memberId = insertMember(connection, "seat-scope-" + suffix);
            long firstOrder = insertOrder(connection, memberId, "seat-movie-a-" + suffix, "shared-showtime");
            long secondOrder = insertOrder(connection, memberId, "seat-movie-b-" + suffix, "shared-showtime");
            long duplicateOrder = insertOrder(connection, memberId, "seat-movie-a-" + suffix, "shared-showtime");

            insertTicketAt(
                    connection, firstOrder, memberId, "seat-movie-a-" + suffix, "shared-showtime", "A01");
            insertTicketAt(
                    connection, secondOrder, memberId, "seat-movie-b-" + suffix, "shared-showtime", "A01");
            assertThrows(SQLException.class, () -> insertTicketAt(
                    connection, duplicateOrder, memberId, "seat-movie-a-" + suffix, "shared-showtime", "A01"));
        } finally {
            connection.rollback();
            connection.setAutoCommit(true);
        }
    }

    private static void insertLegacyResetToken(Connection connection, long memberId, String token) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO member_password_reset_tokens (token, member_id, expires_at) " +
                        "VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 15 MINUTE))")) {
            statement.setString(1, token);
            statement.setLong(2, memberId);
            statement.executeUpdate();
        }
    }

    private static String storedResetToken(Connection connection, long memberId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT token FROM member_password_reset_tokens WHERE member_id = ?")) {
            statement.setLong(1, memberId);
            try (ResultSet resultSet = statement.executeQuery()) {
                assertTrue(resultSet.next());
                return resultSet.getString(1);
            }
        }
    }

    private static void assertOwnerMismatchIsRejectedAndOrderDeleteCascades(Connection connection) throws Exception {
        connection.setAutoCommit(false);
        try {
            String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            long ownerId = insertMember(connection, "mysql-owner-" + suffix);
            long otherMemberId = insertMember(connection, "mysql-other-" + suffix);
            String movieId = "mysql-movie-" + suffix;
            String showtimeId = "mysql-show-" + suffix;
            long orderId = insertOrder(connection, ownerId, movieId, showtimeId);

            assertThrows(SQLException.class, () -> insertTicket(
                    connection,
                    orderId,
                    otherMemberId,
                    movieId,
                    showtimeId,
                    "B01"));
            assertThrows(SQLException.class, () -> insertQuotaSlot(
                    connection,
                    orderId,
                    otherMemberId,
                    movieId,
                    showtimeId));

            insertTicket(connection, orderId, ownerId, movieId, showtimeId, "A01");
            insertQuotaSlot(connection, orderId, ownerId, movieId, showtimeId);

            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM member_orders WHERE id = ?")) {
                statement.setLong(1, orderId);
                assertEquals(1, statement.executeUpdate());
            }

            assertEquals(0, countByOrder(connection, "member_tickets", orderId));
            assertEquals(0, countByOrder(connection, "member_screening_quota_slots", orderId));
        } finally {
            connection.rollback();
            connection.setAutoCommit(true);
        }
    }

    private static UpgradeFixture insertUpgradeFixture(Connection connection) throws SQLException {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        long memberId = insertMember(connection, "mysql-upgrade-" + suffix);
        String movieId = "upgrade-movie-" + suffix;
        String showtimeId = "upgrade-show-" + suffix;
        long orderId = insertOrder(connection, memberId, movieId, showtimeId);
        insertTicket(connection, orderId, memberId, movieId, showtimeId, "C01");
        insertQuotaSlot(connection, orderId, memberId, movieId, showtimeId);
        return new UpgradeFixture(memberId, orderId);
    }

    private static long insertMember(Connection connection, String nickname) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO members (nickname, password) VALUES (?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, nickname);
            statement.setString(2, "not-a-real-password");
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                assertTrue(keys.next());
                return keys.getLong(1);
            }
        }
    }

    private static long insertOrder(
            Connection connection,
            long memberId,
            String movieId,
            String showtimeId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO member_orders " +
                        "(member_id, movie_id, showtime_id, auditorium, total_qty, status) " +
                        "VALUES (?, ?, ?, '1號廳', 1, 'PENDING')",
                Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, memberId);
            statement.setString(2, movieId);
            statement.setString(3, showtimeId);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                assertTrue(keys.next());
                return keys.getLong(1);
            }
        }
    }

    private static void insertTicket(
            Connection connection,
            long orderId,
            long memberId,
            String movieId,
            String showtimeId,
            String seatId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO member_tickets " +
                        "(order_id, member_id, movie_id, showtime_id, show_date, show_start_at, " +
                        "auditorium, seat_id) " +
                        "VALUES (?, ?, ?, ?, CURRENT_DATE, CURRENT_TIMESTAMP, '1號廳', ?)")) {
            statement.setLong(1, orderId);
            statement.setLong(2, memberId);
            statement.setString(3, movieId);
            statement.setString(4, showtimeId);
            statement.setString(5, seatId);
            statement.executeUpdate();
        }
    }

    private static void insertTicketAt(
            Connection connection,
            long orderId,
            long memberId,
            String movieId,
            String showtimeId,
            String seatId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO member_tickets " +
                        "(order_id, member_id, movie_id, showtime_id, show_date, show_start_at, " +
                        "auditorium, seat_id) VALUES (?, ?, ?, ?, '2030-01-01', '2030-01-01 10:00:00', " +
                        "'1號廳', ?)")) {
            statement.setLong(1, orderId);
            statement.setLong(2, memberId);
            statement.setString(3, movieId);
            statement.setString(4, showtimeId);
            statement.setString(5, seatId);
            statement.executeUpdate();
        }
    }

    private static void insertQuotaSlot(
            Connection connection,
            long orderId,
            long memberId,
            String movieId,
            String showtimeId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO member_screening_quota_slots " +
                        "(member_id, movie_id, showtime_id, show_start_at, slot_no, order_id) " +
                        "VALUES (?, ?, ?, CURRENT_TIMESTAMP, 1, ?)")) {
            statement.setLong(1, memberId);
            statement.setString(2, movieId);
            statement.setString(3, showtimeId);
            statement.setLong(4, orderId);
            statement.executeUpdate();
        }
    }

    private static int countByOrder(Connection connection, String tableName, long orderId) throws SQLException {
        String sql = switch (tableName) {
            case "member_tickets" -> "SELECT COUNT(*) FROM member_tickets WHERE order_id = ?";
            case "member_screening_quota_slots" ->
                    "SELECT COUNT(*) FROM member_screening_quota_slots WHERE order_id = ?";
            default -> throw new IllegalArgumentException("Unsupported table: " + tableName);
        };
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, orderId);
            try (ResultSet resultSet = statement.executeQuery()) {
                assertTrue(resultSet.next());
                return resultSet.getInt(1);
            }
        }
    }

    private static void deleteMember(Connection connection, long memberId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM members WHERE id = ?")) {
            statement.setLong(1, memberId);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private static void deleteOrder(Connection connection, long orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM member_orders WHERE id = ?")) {
            statement.setLong(1, orderId);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required when mysql.integration=true");
        }
        return value;
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private static String[] migrationLocations() {
        String configured = System.getenv("MYSQL_TEST_FLYWAY_LOCATIONS");
        if (configured == null || configured.isBlank()) {
            return new String[] { "classpath:db/migration" };
        }
        return configured.trim().split("\\s*,\\s*");
    }

    private record UpgradeFixture(long memberId, long orderId) {
    }
}
