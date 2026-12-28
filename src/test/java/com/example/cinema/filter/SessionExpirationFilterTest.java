package com.example.cinema.filter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.OptionalLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.mockito.Mockito;

import com.example.cinema.config.AppClock;
import com.example.cinema.config.SecurityConfig;
import com.example.cinema.dao.UserDao;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.SessionService.Realm;

@DisplayName("閒置 session 過期過濾器")
class SessionExpirationFilterTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");

    @AfterEach
    void resetClock() throws Exception {
        setClock(Clock.system(ZONE));
    }

    @Test
    @DisplayName("只應清除已閒置過期的 realm")
    void shouldExpireOnlyIdleRealm() throws Exception {
        SessionService sessionService = new SessionService();
        MockHttpSession session = new MockHttpSession();
        Object memberContext = new Object();
        Object employeeContext = new Object();

        setClock(Clock.fixed(Instant.parse("2026-08-31T00:00:00Z"), ZONE));
        sessionService.establishSession(session, Realm.MEMBER);
        session.setAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY, memberContext);

        setClock(Clock.fixed(Instant.parse("2026-08-31T00:05:00Z"), ZONE));
        sessionService.establishSession(session, Realm.EMPLOYEE);
        session.setAttribute(SecurityConfig.EMPLOYEE_SECURITY_CONTEXT_KEY, employeeContext);

        setClock(Clock.fixed(Instant.parse("2026-08-31T00:10:00Z"), ZONE));
        SessionExpirationFilter filter = new SessionExpirationFilter(sessionService, Duration.ofMinutes(10));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/member");
        request.setSession(session);

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertFalse(sessionService.isAuthenticated(session, Realm.MEMBER));
        assertNull(session.getAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY));
        assertTrue(sessionService.isAuthenticated(session, Realm.EMPLOYEE));
        assertSame(employeeContext, session.getAttribute(SecurityConfig.EMPLOYEE_SECURITY_CONTEXT_KEY));
    }

    @Test
    @DisplayName("會員 credential version 不一致時應清除舊 session")
    void shouldExpireMemberSessionAfterCredentialVersionChanges() throws Exception {
        SessionService sessionService = new SessionService();
        UserDao userDao = Mockito.mock(UserDao.class);
        MockHttpSession session = new MockHttpSession();
        sessionService.establishSession(session, Realm.MEMBER, 0L);
        session.setAttribute(
                SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(new UsernamePasswordAuthenticationToken(
                        "member01", "N/A", java.util.List.of(() -> "ROLE_MEMBER"))));
        Mockito.when(userDao.findMemberCredentialVersion("member01"))
                .thenReturn(OptionalLong.of(1L));

        SessionExpirationFilter filter = new SessionExpirationFilter(sessionService, userDao, Duration.ofMinutes(10));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/member");
        request.setSession(session);

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertFalse(sessionService.isAuthenticated(session, Realm.MEMBER));
        assertNull(session.getAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY));
    }

    private static void setClock(Clock clock) throws Exception {
        Field field = AppClock.class.getDeclaredField("clock");
        field.setAccessible(true);
        field.set(null, clock);
    }
}
