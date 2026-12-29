package com.example.cinema.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.EmployeeAdminDao;

@Service
public class EmployeeAdminService {

    private final EmployeeAdminDao employeeAdminDao;

    public EmployeeAdminService(EmployeeAdminDao employeeAdminDao) {
        this.employeeAdminDao = employeeAdminDao;
    }

    public AuditDashboardData loadAuditDashboard(int hours) {
        int safeHours = Math.max(1, Math.min(168, hours));
        Instant since = AppClock.nowInstant().minus(safeHours, ChronoUnit.HOURS);
        List<Map<String, Object>> recentFailures = employeeAdminDao.findRecentFailures(since);
        List<Map<String, Object>> actionStats = employeeAdminDao.findActionStats(since);
        int totalEvents = employeeAdminDao.countTotalEvents(since);
        int failedEvents = employeeAdminDao.countFailedEvents(since);
        int paymentFailures = employeeAdminDao.countPaymentFailures(since);
        int cancellationCount = employeeAdminDao.countCancelledOrders(since);
        return new AuditDashboardData(
                safeHours,
                recentFailures,
                actionStats,
                totalEvents,
                failedEvents,
                paymentFailures,
                cancellationCount);
    }

    public RoleManagementData loadRoleManagement() {
        return new RoleManagementData(
                employeeAdminDao.findRoles(),
                employeeAdminDao.findEmployees());
    }

    @Transactional
    public boolean updateEmployeeRole(String nickname, String roleCode, String actorId) {
        String safeNickname = nickname == null ? "" : nickname.trim();
        String safeRole = roleCode == null ? "" : roleCode.trim().toUpperCase();
        String safeActorId = actorId == null || actorId.isBlank() ? "unknown" : actorId.trim();
        if (safeNickname.isBlank() || safeRole.isBlank()) {
            throw new IllegalArgumentException("請選擇要調整的帳號與角色。");
        }

        employeeAdminDao.lockRoleId("ADMIN")
                .orElseThrow(() -> new IllegalStateException("系統缺少 ADMIN 角色設定。"));
        long targetRoleId = employeeAdminDao.findRoleId(safeRole)
                .orElseThrow(() -> new IllegalArgumentException("不存在的角色：" + safeRole));
        String currentRole = employeeAdminDao.findEmployeeRoleForUpdate(safeNickname).orElse(null);
        if (currentRole == null) {
            return false;
        }
        if ("ADMIN".equalsIgnoreCase(currentRole)
                && !"ADMIN".equalsIgnoreCase(safeRole)
                && employeeAdminDao.countEmployeesByRole("ADMIN") <= 1) {
            throw new IllegalArgumentException("不能降權系統中最後一名 ADMIN。");
        }
        if (currentRole.equalsIgnoreCase(safeRole)) {
            return true;
        }

        int updated = employeeAdminDao.updateEmployeeRole(safeNickname, targetRoleId);
        if (updated <= 0) {
            return false;
        }
        employeeAdminDao.insertRoleUpdateAudit(safeActorId, safeNickname, safeRole);
        return true;
    }

    public record AuditDashboardData(
            int hours,
            List<Map<String, Object>> recentFailures,
            List<Map<String, Object>> actionStats,
            int totalEvents,
            int failedEvents,
            int paymentFailures,
            int cancellationCount) {
    }

    public record RoleManagementData(
            List<Map<String, Object>> roles,
            List<Map<String, Object>> employees) {
    }
}
