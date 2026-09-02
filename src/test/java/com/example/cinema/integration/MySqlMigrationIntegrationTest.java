package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.example.cinema.exception.RateLimitExceededException;
import com.example.cinema.service.ApiRateLimitService;

@EnabledIfSystemProperty(named = "mysql.integration", matches = "true")
@DisplayName("MySQL migration 整合測試")
class MySqlMigrationIntegrationTest {

    private static final String EXPECTED_VERSION = "45";

    @Test
    @DisplayName("應在 MySQL 完整套用 migration 並強制訂單擁有者外鍵")
    void shouldMigrateAndEnforceOrderReservationForeignKeys() throws Exception {
        String url = requiredEnvironment("MYSQL_TEST_URL");
        String username = requiredEnvironment("MYSQL_TEST_USERNAME");
        String password = requiredEnvironment("MYSQL_TEST_PASSWORD");
        String[] locations = migrationLocations();

        Flyway throughVersion44 = Flyway.configure()
                .dataSource(url, username, password)
                .locations(locations)
                .cleanDisabled(true)
                .target(MigrationVersion.fromVersion("44"))
                .load();
        MigrateResult version44Migration = throughVersion44.migrate();
        assertTrue(version44Migration.success, "V44 migration 必須成功");

        UpgradeFixture upgradeFixture;
        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            assertEquals("44", currentVersion(connection));
            upgradeFixture = insertUpgradeFixture(connection);
        }

        Flyway flyway = Flyway.configure()
                .dataSource(url, username, password)
                .locations(locations)
                .cleanDisabled(true)
                .load();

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
            assertOwnerMismatchIsRejectedAndOrderDeleteCascades(connection);
            deleteMember(connection, upgradeFixture.memberId());
        }

        assertRateLimitIsAtomicAcrossIndependentServices(url, username, password);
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

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required when mysql.integration=true");
        }
        return value;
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
