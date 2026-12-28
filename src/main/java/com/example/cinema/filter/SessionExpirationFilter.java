package com.example.cinema.filter;

import java.io.IOException;
import java.time.Duration;
import java.util.OptionalLong;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.example.cinema.config.SecurityConfig;
import com.example.cinema.dao.UserDao;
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
    private final UserDao userDao;
    private final Duration idleTimeout;

    @org.springframework.beans.factory.annotation.Autowired
    public SessionExpirationFilter(
            SessionService sessionService,
            ObjectProvider<UserDao> userDaoProvider,
            @Value("${server.servlet.session.timeout:10m}") Duration idleTimeout) {
        this(sessionService, userDaoProvider.getIfAvailable(), idleTimeout);
    }

    public SessionExpirationFilter(SessionService sessionService, Duration idleTimeout) {
        this(sessionService, (UserDao) null, idleTimeout);
    }

    public SessionExpirationFilter(SessionService sessionService, UserDao userDao, Duration idleTimeout) {
        this.sessionService = sessionService;
        this.userDao = userDao;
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
        if (!sessionService.isAuthenticated(session, realm)) {
            return;
        }
        if (realm == Realm.MEMBER && !isCredentialVersionCurrent(session, securityContextKey)) {
            session.removeAttribute(securityContextKey);
            sessionService.clearAuthentication(session, realm);
            return;
        }
        if (!sessionService.isSessionExpired(session, realm, idleTimeout)) {
            return;
        }
        session.removeAttribute(securityContextKey);
        sessionService.clearAuthentication(session, realm);
    }

    private boolean isCredentialVersionCurrent(HttpSession session, String securityContextKey) {
        if (userDao == null) {
            return true;
        }
        Object value = session.getAttribute(securityContextKey);
        if (!(value instanceof org.springframework.security.core.context.SecurityContext context)
                || context.getAuthentication() == null) {
            // Legacy callers may only have the realm marker; there is no username to validate.
            return true;
        }
        try {
            OptionalLong databaseVersion = userDao.findMemberCredentialVersion(context.getAuthentication().getName());
            return databaseVersion.isEmpty()
                    || databaseVersion.getAsLong() == sessionService.credentialVersion(session, Realm.MEMBER);
        } catch (org.springframework.dao.DataAccessException ex) {
            return false;
        }
    }
}
