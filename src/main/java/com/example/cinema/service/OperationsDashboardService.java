package com.example.cinema.service;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.example.cinema.exception.ServiceUnavailableException;

@Service
public class OperationsDashboardService {

    private final JdbcTemplate jdbcTemplate;
    private final int pendingTimeoutMinutes;
    private final int notificationRetentionDays;
    private final boolean fallbackEnabled;

    @Autowired
    public OperationsDashboardService(
            JdbcTemplate jdbcTemplate,
            @Value("${app.order.pending-timeout-minutes:15}") int pendingTimeoutMinutes,
            @Value("${app.notification.retention-days:30}") int notificationRetentionDays,
            @Value("${app.data-access.fallback-enabled:false}") boolean fallbackEnabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.pendingTimeoutMinutes = Math.max(1, pendingTimeoutMinutes);
        this.notificationRetentionDays = Math.max(1, notificationRetentionDays);
        this.fallbackEnabled = fallbackEnabled;
    }

    OperationsDashboardService(
            JdbcTemplate jdbcTemplate,
            int pendingTimeoutMinutes,
            int notificationRetentionDays) {
        this(jdbcTemplate, pendingTimeoutMinutes, notificationRetentionDays, true);
    }

    public ManagerDashboardMetrics managerMetrics() {
        return new ManagerDashboardMetrics(
                intQuery("SELECT COALESCE(LEAST(100, ROUND(" +
                        "(SELECT COUNT(*) FROM member_tickets mt " +
                        "JOIN member_orders mo ON mo.id = mt.order_id " +
                        "WHERE mo.status = 'PAID' AND DATE(mt.show_start_at) = CURRENT_DATE) / " +
                        "NULLIF((SELECT COUNT(*) * 96 FROM movie_showtimes ms " +
                        "JOIN movie_catalog mc ON mc.movie_id = ms.movie_id AND mc.enabled = 1 " +
                        "LEFT JOIN showtime_overrides so ON so.movie_id = ms.movie_id AND so.showtime_id = ms.showtime_id " +
                        "WHERE COALESCE(so.enabled, ms.enabled) = 1), 0) * 100, 0)), 0)"),
                stringQuery("SELECT DATE_FORMAT(mt.show_start_at, '%H:%i') FROM member_tickets mt " +
                        "JOIN member_orders mo ON mo.id = mt.order_id " +
                        "WHERE mo.status = 'PAID' AND DATE(mt.show_start_at) = CURRENT_DATE " +
                        "GROUP BY DATE_FORMAT(mt.show_start_at, '%H:%i') " +
                        "ORDER BY COUNT(*) DESC, DATE_FORMAT(mt.show_start_at, '%H:%i') ASC LIMIT 1", "--"),
                intQuery("SELECT COUNT(*) FROM maintenance_requests WHERE status IN ('OPEN','IN_PROGRESS')"),
                intQuery("SELECT COUNT(*) FROM member_orders WHERE status = 'CANCELLED' AND DATE(cancelled_at) = CURRENT_DATE"),
                intQuery("SELECT COUNT(*) FROM member_orders WHERE status = 'PAID' AND DATE(paid_at) = CURRENT_DATE"));
    }

    public ItDashboardMetrics itMetrics() {
        int total24h = intQuery("SELECT COUNT(*) FROM audit_logs WHERE created_at >= DATE_SUB(NOW(), INTERVAL 24 HOUR)");
        int failed24h = intQuery(
                "SELECT COUNT(*) FROM audit_logs WHERE created_at >= DATE_SUB(NOW(), INTERVAL 24 HOUR) AND result <> 'SUCCESS'");
        int paymentFailed24h = intQuery(
                "SELECT COUNT(*) FROM audit_logs WHERE created_at >= DATE_SUB(NOW(), INTERVAL 24 HOUR) " +
                        "AND action = 'ORDER_PAY' AND result <> 'SUCCESS'");
        int paymentTotal24h = intQuery(
                "SELECT COUNT(*) FROM audit_logs WHERE created_at >= DATE_SUB(NOW(), INTERVAL 24 HOUR) " +
                        "AND action = 'ORDER_PAY'");
        int errorRate = total24h <= 0 ? 0 : (failed24h * 100 / total24h);
        int paymentFailRate = paymentTotal24h <= 0 ? 0 : (paymentFailed24h * 100 / paymentTotal24h);
        return new ItDashboardMetrics(
                Math.max(0, 100 - errorRate),
                total24h,
                failed24h,
                paymentFailed24h,
                paymentFailRate);
    }

    public AdminDashboardMetrics adminMetrics() {
        int todayRevenue = intQuery(
                "SELECT COALESCE(SUM(total_price), 0) FROM member_orders WHERE status = 'PAID' AND DATE(paid_at) = CURRENT_DATE");
        int todayAudience = intQuery(
                "SELECT COALESCE(SUM(total_qty), 0) FROM member_orders WHERE status = 'PAID' AND DATE(paid_at) = CURRENT_DATE");
        int todayCancel = intQuery(
                "SELECT COUNT(*) FROM member_orders WHERE status = 'CANCELLED' AND DATE(cancelled_at) = CURRENT_DATE");
        int roleChanges7d = intQuery(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'EMPLOYEE_ROLE_UPDATE' " +
                        "AND created_at >= DATE_SUB(NOW(), INTERVAL 7 DAY)");
        List<Map<String, Object>> roleSummary = safeList(
                "SELECT r.code AS role_code, r.name AS role_name, COUNT(e.id) AS member_count " +
                        "FROM roles r LEFT JOIN employee e ON e.role_id = r.id " +
                        "GROUP BY r.id, r.code, r.name ORDER BY r.level DESC");
        return new AdminDashboardMetrics(todayRevenue, todayAudience, todayCancel, roleChanges7d, roleSummary);
    }

    public CleanupSnapshot cleanupSnapshot() {
        int expiredPendingOrders = intQuery(
                "SELECT COUNT(*) FROM member_orders WHERE status IN ('PENDING', 'FAILED') " +
                        "AND created_at < DATE_SUB(NOW(), INTERVAL " + pendingTimeoutMinutes + " MINUTE)");
        int expiredNotifications = intQuery(
                "SELECT COUNT(*) FROM notifications WHERE created_at < DATE_SUB(NOW(), INTERVAL " +
                        notificationRetentionDays + " DAY)");
        return new CleanupSnapshot(expiredPendingOrders, expiredNotifications);
    }

    private int intQuery(String sql) {
        try {
            Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
            return value == null ? 0 : value.intValue();
        } catch (DataAccessException ex) {
            if (fallbackEnabled) {
                return 0;
            }
            throw unavailable(ex);
        }
    }

    private String stringQuery(String sql, String fallback) {
        try {
            String value = jdbcTemplate.queryForObject(sql, String.class);
            if (value == null || value.isBlank()) {
                return fallback;
            }
            return value;
        } catch (EmptyResultDataAccessException ex) {
            return fallback;
        } catch (DataAccessException ex) {
            if (fallbackEnabled) {
                return fallback;
            }
            throw unavailable(ex);
        }
    }

    private List<Map<String, Object>> safeList(String sql) {
        try {
            return jdbcTemplate.queryForList(sql);
        } catch (DataAccessException ex) {
            if (fallbackEnabled) {
                return List.of();
            }
            throw unavailable(ex);
        }
    }

    private ServiceUnavailableException unavailable(DataAccessException cause) {
        return new ServiceUnavailableException("營運指標資料暫時無法讀取。", cause);
    }

    public record ManagerDashboardMetrics(
            int occupancyRate,
            String peakTime,
            int openMaintenanceCount,
            int todayCancellationCount,
            int todayPaidOrders) {
    }

    public record ItDashboardMetrics(
            int auditSuccessRatePercent,
            int totalEvents24h,
            int failedEvents24h,
            int paymentFailed24h,
            int paymentFailRatePercent) {
    }

    public record AdminDashboardMetrics(
            int todayRevenue,
            int todayAudience,
            int todayCancel,
            int roleChanges7d,
            List<Map<String, Object>> roleSummary) {
    }

    public record CleanupSnapshot(
            int expiredPendingOrders,
            int expiredNotifications) {
    }
}
