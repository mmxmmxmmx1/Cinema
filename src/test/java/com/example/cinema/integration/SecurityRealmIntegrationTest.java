package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.example.cinema.config.SecurityConfig;
import com.example.cinema.filter.SessionExpirationFilter;
import com.example.cinema.service.LoginAttemptService;
import com.example.cinema.service.EmployeeAdminService;
import com.example.cinema.service.MemberLoyaltyService;
import com.example.cinema.service.MemberOrderQueryService;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.SessionService.Realm;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("會員與員工 realm 安全整合測試")
class SecurityRealmIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LoginAttemptService loginAttemptService;

    @Autowired
    private EmployeeAdminService employeeAdminService;

    @Autowired
    private SessionExpirationFilter sessionExpirationFilter;

    @MockitoBean
    private MemberLoyaltyService memberLoyaltyService;

    @MockitoBean
    private MemberOrderQueryService memberOrderQueryService;

    @BeforeEach
    void setUpSecuritySchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS login_attempt_state");
        jdbcTemplate.execute("DROP TABLE IF EXISTS audit_logs");
        jdbcTemplate.execute("DROP TABLE IF EXISTS employee");
        jdbcTemplate.execute("DROP TABLE IF EXISTS roles");
        jdbcTemplate.execute("DROP TABLE IF EXISTS members");

        jdbcTemplate.execute(
                "CREATE TABLE roles (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "code VARCHAR(50) NOT NULL UNIQUE, " +
                        "name VARCHAR(100) NOT NULL, " +
                        "description VARCHAR(255), " +
                        "level INT NOT NULL)");
        jdbcTemplate.execute(
                "CREATE TABLE employee (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "nickname VARCHAR(100) NOT NULL UNIQUE, " +
                        "first_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "last_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "email VARCHAR(255), " +
                        "phone VARCHAR(50), " +
                        "password VARCHAR(255) NOT NULL, " +
                        "role_id BIGINT NOT NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE members (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "nickname VARCHAR(100) NOT NULL UNIQUE, " +
                        "first_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "last_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "email VARCHAR(255), " +
                        "phone VARCHAR(50), " +
                        "password VARCHAR(255) NOT NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE login_attempt_state (" +
                        "realm VARCHAR(20) NOT NULL, " +
                        "username VARCHAR(100) NOT NULL, " +
                        "failed_attempts INT NOT NULL DEFAULT 0, " +
                        "locked_until TIMESTAMP NULL, " +
                        "last_seen TIMESTAMP NOT NULL, " +
                        "PRIMARY KEY (realm, username))");
        jdbcTemplate.execute(
                "CREATE TABLE audit_logs (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "actor_type VARCHAR(30) NOT NULL, " +
                        "actor_id VARCHAR(100) NOT NULL, " +
                        "action VARCHAR(100) NOT NULL, " +
                        "target_type VARCHAR(50), " +
                        "target_id VARCHAR(100), " +
                        "result VARCHAR(20) NOT NULL, " +
                        "detail VARCHAR(1000), " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.update(
                "INSERT INTO roles (code, name, description, level) VALUES " +
                        "('EMPLOYEE', 'Employee', '', 10), ('ADMIN', 'Admin', '', 99)");
        jdbcTemplate.update(
                "INSERT INTO members (nickname, password) VALUES (?, ?)",
                "member01",
                passwordEncoder.encode("member123"));
        jdbcTemplate.update(
                "INSERT INTO employee (nickname, password, role_id) " +
                        "VALUES (?, ?, (SELECT id FROM roles WHERE code = 'ADMIN'))",
                "admin01",
                passwordEncoder.encode("admin123"));

        when(memberLoyaltyService.currentPoints(anyString())).thenReturn(0);
        when(memberOrderQueryService.listUpcomingBookings(anyString(), anyInt())).thenReturn(List.of());
    }

    @Test
    @DisplayName("會員來源 IP 被鎖後，正確密碼也不得留下會員登入 context")
    void shouldClearMemberContextAfterSuccessfulCredentialsFromLockedIp() throws Exception {
        lockIp(Realm.MEMBER);

        MvcResult result = mockMvc.perform(post("/member/login")
                        .with(csrf())
                        .param("username", "member01")
                        .param("password", "member123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/member/login?error"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(session);
        assertNull(session.getAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY));
        assertFalse(Boolean.TRUE.equals(session.getAttribute("memberAuthenticated")));
    }

    @Test
    @DisplayName("員工來源 IP 被鎖後，正確密碼也不得留下員工登入 context")
    void shouldClearEmployeeContextAfterSuccessfulCredentialsFromLockedIp() throws Exception {
        lockIp(Realm.EMPLOYEE);

        MvcResult result = mockMvc.perform(post("/employee/login")
                        .with(csrf())
                        .param("username", "admin01")
                        .param("password", "admin123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/employee/login?error"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(session);
        assertNull(session.getAttribute(SecurityConfig.EMPLOYEE_SECURITY_CONTEXT_KEY));
        assertFalse(Boolean.TRUE.equals(session.getAttribute("employeeAuthenticated")));
    }

    @Test
    @DisplayName("同一 IP 對多個有效帳號登入失敗也應被鎖定")
    void shouldLockIpWhenSprayingAcrossValidAccounts() throws Exception {
        for (int i = 2; i <= LoginAttemptService.MAX_ATTEMPTS; i++) {
            jdbcTemplate.update(
                    "INSERT INTO members (nickname, password) VALUES (?, ?)",
                    "member0" + i,
                    passwordEncoder.encode("member123"));
        }

        for (int i = 1; i <= LoginAttemptService.MAX_ATTEMPTS; i++) {
            mockMvc.perform(post("/member/login")
                            .with(csrf())
                            .param("username", "member0" + i)
                            .param("password", "wrong-password"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/member/login?error"));
        }

        assertTrue(loginAttemptService.getStatus(Realm.MEMBER, "127.0.0.1").locked());
        mockMvc.perform(post("/member/login")
                        .with(csrf())
                        .param("username", "member01")
                        .param("password", "member123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/member/login?error"));
    }

    @Test
    @DisplayName("會員自訂 realm session 應可存取 default chain 下的摘要 API")
    void shouldAllowMemberRealmSessionToReadSummaryApi() throws Exception {
        MockHttpSession session = loginMember();

        mockMvc.perform(get("/api/member/summary").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points").value(0));
    }

    @Test
    @DisplayName("存活與就緒探針不應要求登入")
    void shouldExposeHealthProbesWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.db").value("UP"));
    }

    @Test
    @DisplayName("管理員被降權後，舊 session 應立即失去管理員路徑權限")
    void shouldRejectExistingAdminSessionAfterDatabaseDemotion() throws Exception {
        MockHttpSession session = loginEmployee();
        jdbcTemplate.update(
                "UPDATE employee SET role_id = (SELECT id FROM roles WHERE code = 'EMPLOYEE') WHERE nickname = ?",
                "admin01");

        mockMvc.perform(get("/employee/admin/dashboard").session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("角色服務不得降權最後一名 ADMIN")
    void shouldKeepAtLeastOneAdmin() {
        assertThrows(
                IllegalArgumentException.class,
                () -> employeeAdminService.updateEmployeeRole("admin01", "EMPLOYEE", "admin01"));

        assertEquals(
                "ADMIN",
                jdbcTemplate.queryForObject(
                        "SELECT r.code FROM employee e JOIN roles r ON r.id = e.role_id WHERE e.nickname = 'admin01'",
                        String.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class));
    }

    @Test
    @DisplayName("兩名 ADMIN 同時降權時只能成功一筆")
    void shouldSerializeConcurrentAdminDemotions() throws Exception {
        jdbcTemplate.update(
                "INSERT INTO employee (nickname, password, role_id) " +
                        "VALUES (?, ?, (SELECT id FROM roles WHERE code = 'ADMIN'))",
                "admin02",
                passwordEncoder.encode("admin123"));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger updated = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (String nickname : List.of("admin01", "admin02")) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        if (employeeAdminService.updateEmployeeRole(nickname, "EMPLOYEE", "admin01")) {
                            updated.incrementAndGet();
                        }
                    } catch (IllegalArgumentException ex) {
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

        assertEquals(1, updated.get());
        assertEquals(1, rejected.get());
        assertEquals(
                1,
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM employee e JOIN roles r ON r.id = e.role_id WHERE r.code = 'ADMIN'",
                        Integer.class));
    }

    @Test
    @DisplayName("稽核寫入失敗時角色變更應一併回滾")
    void shouldRollbackRoleChangeWhenAuditWriteFails() {
        jdbcTemplate.update(
                "INSERT INTO employee (nickname, password, role_id) " +
                        "VALUES (?, ?, (SELECT id FROM roles WHERE code = 'ADMIN'))",
                "admin02",
                passwordEncoder.encode("admin123"));
        jdbcTemplate.execute("DROP TABLE audit_logs");

        assertThrows(
                DataAccessException.class,
                () -> employeeAdminService.updateEmployeeRole("admin01", "EMPLOYEE", "admin02"));

        assertEquals(
                "ADMIN",
                jdbcTemplate.queryForObject(
                        "SELECT r.code FROM employee e JOIN roles r ON r.id = e.role_id WHERE e.nickname = 'admin01'",
                        String.class));
    }

    private MockHttpSession loginMember() throws Exception {
        MvcResult result = mockMvc.perform(post("/member/login")
                        .with(csrf())
                        .param("username", "member01")
                        .param("password", "member123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/member"))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private MockHttpSession loginEmployee() throws Exception {
        MvcResult result = mockMvc.perform(post("/employee/login")
                        .with(csrf())
                        .param("username", "admin01")
                        .param("password", "admin123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/employee/admin/dashboard"))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private void lockIp(Realm realm) {
        for (int i = 0; i < LoginAttemptService.MAX_ATTEMPTS; i++) {
            loginAttemptService.registerFailure(realm, "127.0.0.1");
        }
    }
}
