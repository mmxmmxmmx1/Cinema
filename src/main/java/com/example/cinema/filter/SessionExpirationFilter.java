package com.example.cinema.filter;

import java.io.IOException;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.example.cinema.config.SecurityConfig;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.SessionService.Realm;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@ConditionalOnBean(SessionService.class)
public class SessionExpirationFilter extends OncePerRequestFilter {

    private final SessionService sessionService;
    private final Duration idleTimeout;

    public SessionExpirationFilter(
            SessionService sessionService,
            @Value("${server.servlet.session.timeout:10m}") Duration idleTimeout) {
        this.sessionService = sessionService;
        this.idleTimeout = idleTimeout;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null) {
            expireRealmIfIdle(session, Realm.MEMBER, SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY);
            expireRealmIfIdle(session, Realm.EMPLOYEE, SecurityConfig.EMPLOYEE_SECURITY_CONTEXT_KEY);
        }
        filterChain.doFilter(request, response);
    }

    private void expireRealmIfIdle(HttpSession session, Realm realm, String securityContextKey) {
        if (!sessionService.isAuthenticated(session, realm)
                || !sessionService.isSessionExpired(session, realm, idleTimeout)) {
            return;
        }
        session.removeAttribute(securityContextKey);
        sessionService.clearAuthentication(session, realm);
    }
}
