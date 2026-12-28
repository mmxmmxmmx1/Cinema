package com.example.cinema.config;

import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import com.example.cinema.dao.UserDao;
import com.example.cinema.model.User;
import com.example.cinema.service.LoginAttemptService;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URLEncoder;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfException;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    public static final String MEMBER_SECURITY_CONTEXT_KEY = "SPRING_SECURITY_CONTEXT_MEMBER";
    public static final String EMPLOYEE_SECURITY_CONTEXT_KEY = "SPRING_SECURITY_CONTEXT_EMPLOYEE";

    private static final String STANDARD_CSP = String.join("; ",
            "default-src 'self'",
            "img-src 'self' https: data:",
            "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
            "font-src 'self' https://fonts.gstatic.com data:",
            "script-src 'self'",
            "connect-src 'self'",
            "object-src 'none'",
            "base-uri 'self'",
            "frame-ancestors 'self'",
            "form-action 'self'");

    private static final String[] SPA_CLIENT_ROUTE_PATTERNS = { "/movies/**", "/checkout/**", "/orders/**" };

    private final UserDao userDao;
    private final SessionService sessionService;
    private final LoginAttemptService loginAttemptService;
    private final ObjectProvider<UserService> userServiceProvider;
    private final boolean csrfCookieSecure;
    private final String csrfCookieSameSite;

    public SecurityConfig(UserDao userDao,
            SessionService sessionService,
            LoginAttemptService loginAttemptService,
            ObjectProvider<UserService> userServiceProvider,
            @Value("${app.security.csrf-cookie-secure:false}") boolean csrfCookieSecure,
            @Value("${app.security.csrf-cookie-same-site:Lax}") String csrfCookieSameSite) {
        this.userDao = userDao;
        this.sessionService = sessionService;
        this.loginAttemptService = loginAttemptService;
        this.userServiceProvider = userServiceProvider;
        this.csrfCookieSecure = csrfCookieSecure;
        this.csrfCookieSameSite = csrfCookieSameSite;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repo = CookieCsrfTokenRepository.withHttpOnlyFalse();
        // Force a site-wide cookie path so /api/csrf and /member/api/** share the same token cookie.
        repo.setCookiePath("/");
        repo.setCookieName("XSRF-TOKEN");
        repo.setHeaderName("X-XSRF-TOKEN");
        repo.setCookieCustomizer(builder -> builder
                .secure(csrfCookieSecure)
                .sameSite(normalizeSameSite(csrfCookieSameSite)));
        return repo;
    }

    private static String normalizeSameSite(String raw) {
        if (raw == null) {
            return "Lax";
        }
        String value = raw.trim();
        if (value.equalsIgnoreCase("Strict")) {
            return "Strict";
        }
        if (value.equalsIgnoreCase("None")) {
            return "None";
        }
        return "Lax";
    }

    @Bean("memberSecurityContextRepository")
    public SecurityContextRepository memberSecurityContextRepository() {
        HttpSessionSecurityContextRepository repo = new HttpSessionSecurityContextRepository();
        repo.setSpringSecurityContextKey(MEMBER_SECURITY_CONTEXT_KEY);
        return repo;
    }

    @Bean("employeeSecurityContextRepository")
    public SecurityContextRepository employeeSecurityContextRepository() {
        HttpSessionSecurityContextRepository repo = new HttpSessionSecurityContextRepository();
        repo.setSpringSecurityContextKey(EMPLOYEE_SECURITY_CONTEXT_KEY);
        return repo;
    }

    @Bean
    @Order(1)
    public SecurityFilterChain employeeSecurityFilterChain(
            HttpSecurity http,
            @Qualifier("employeeSecurityContextRepository") SecurityContextRepository employeeSecurityContextRepository)
            throws Exception {
        http.securityMatcher("/employee/**")
                .userDetailsService(username -> {
                    // ⚠️ 重要：在驗證密碼之前先檢查帳號是否被鎖定
                    var employeeStatus = loginAttemptService.getStatus(SessionService.Realm.EMPLOYEE, username);
                    if (employeeStatus.locked()) {
                        long minutes = Math.max(1, (employeeStatus.lockDuration().getSeconds() + 59) / 60);
                        throw new LockedException("帳號已被鎖定 " + minutes + " 分鐘，請稍後再試。");
                    }
                    
                    // 只從 employee 表查詢
                    User user = userDao.findEmployeeByUsername(username)
                            .orElseThrow(() -> new UsernameNotFoundException("Employee not found: " + username));
                    return new org.springframework.security.core.userdetails.User(
                            user.getUsername(),
                            user.getPassword(),
                            user.getRoles().stream()
                                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role.getCode()))
                                    .collect(Collectors.toList()));
                })
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/employee/login", "/employee/login/").permitAll()
                        .requestMatchers("/employee", "/employee/", "/employee/dashboard")
                        .hasAnyRole("EMPLOYEE", "IT", "MANAGER", "ADMIN")
                        .requestMatchers("/employee/it/**").access((authentication, context) -> {
                            return hasMinimumLevel(authentication.get(), 20);
                        })
                        .requestMatchers("/employee/manager/**").access((authentication, context) -> {
                            return hasMinimumLevel(authentication.get(), 30);
                        })
                        .requestMatchers("/employee/admin/**").access((authentication, context) ->
                                hasCurrentEmployeeRole(authentication.get(), "ADMIN"))
                        .requestMatchers("/employee/**").hasAnyRole("EMPLOYEE", "IT", "MANAGER", "ADMIN")
                        .anyRequest().authenticated())
                .securityContext(context -> context
                        .securityContextRepository(employeeSecurityContextRepository))

                // Keep CSRF enabled for employee pages.
                // Only ignore non-sensitive heartbeat endpoints.
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository())
                        .ignoringRequestMatchers(
                                "/employee/activity",
                                "/employee/it/activity",
                                "/employee/manager/activity",
                                "/employee/admin/activity"))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(STANDARD_CSP))
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .preload(true)
                                .maxAgeInSeconds(31536000))
                        .frameOptions(frame -> frame.sameOrigin())
                        .referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .permissionsPolicyHeader(policy -> policy.policy("camera=(), microphone=(), geolocation=()")))
                .formLogin(login -> login
                        .loginPage("/employee/login").permitAll()
                        .loginProcessingUrl("/employee/login")
                        .failureHandler((request, response, exception) -> {
                            String username = request.getParameter("username");
                            String clientIp = getClientIp(request);

                            var status = registerLoginFailure(
                                    SessionService.Realm.EMPLOYEE,
                                    username,
                                    clientIp);
                            HttpSession session = request.getSession(true);
                            sessionService.applyFailureFeedback(session, SessionService.Realm.EMPLOYEE, status);
                            response.sendRedirect("/employee/login?error");
                        })
                        .successHandler((request, response, authentication) -> {
                            String username = authentication.getName();
                            String clientIp = getClientIp(request);

                            // ✅ 帳號鎖定檢查已移至 userDetailsService()，這裡只檢查 IP 鎖定
                            // 檢查 IP 是否被鎖定
                            var ipStatus = loginAttemptService.getStatus(SessionService.Realm.EMPLOYEE, clientIp);
                            if (ipStatus != null && ipStatus.locked()) {
                                HttpSession session = request.getSession(true);
                                sessionService.applyFailureFeedback(session, SessionService.Realm.EMPLOYEE, ipStatus);
                                SecurityContextHolder.clearContext();
                                employeeSecurityContextRepository.saveContext(
                                        SecurityContextHolder.createEmptyContext(), request, response);
                                session.removeAttribute(EMPLOYEE_SECURITY_CONTEXT_KEY);
                                sessionService.clearAuthentication(session, SessionService.Realm.EMPLOYEE);
                                response.sendRedirect("/employee/login?error");
                                return;
                            }

                            HttpSession session = request.getSession(true);
                            loginAttemptService.registerSuccess(SessionService.Realm.EMPLOYEE, username);
                            loginAttemptService.registerSuccess(SessionService.Realm.EMPLOYEE, clientIp);
                            sessionService.establishSession(session, SessionService.Realm.EMPLOYEE);
                            sessionService.resetAttempts(session, SessionService.Realm.EMPLOYEE);
                            refreshCsrfCookie(request, response);

                            String redirectUrl = determineEmployeeRedirectUrl(authentication);
                            response.sendRedirect(redirectUrl);
                        }))
                .logout(logout -> logout
                        .logoutUrl("/employee/logout")
                        .invalidateHttpSession(false)
                        .logoutSuccessHandler((request, response, authentication) -> {
                            var session = request.getSession(false);
                            if (session != null) {
                                session.removeAttribute(EMPLOYEE_SECURITY_CONTEXT_KEY);
                                sessionService.clearAuthentication(session, SessionService.Realm.EMPLOYEE);
                                sessionService.resetAttempts(session, SessionService.Realm.EMPLOYEE);
                            }
                            SecurityContextHolder.clearContext();
                            response.sendRedirect("/employee/login");
                        })
                        .permitAll());
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain memberSecurityFilterChain(
            HttpSecurity http,
            @Qualifier("memberSecurityContextRepository") SecurityContextRepository memberSecurityContextRepository)
            throws Exception {
        http.securityMatcher("/member/**")
                .userDetailsService(username -> {
                    // ⚠️ 重要：在驗證密碼之前先檢查帳號是否被鎖定
                    var memberStatus = loginAttemptService.getStatus(SessionService.Realm.MEMBER, username);
                    if (memberStatus.locked()) {
                        long minutes = Math.max(1, (memberStatus.lockDuration().getSeconds() + 59) / 60);
                        throw new LockedException("帳號已被鎖定 " + minutes + " 分鐘，請稍後再試。");
                    }
                    
                    // 只從 members 表查詢
                    User user = userDao.findMemberByUsername(username)
                            .orElseThrow(() -> new UsernameNotFoundException("Member not found: " + username));
                    return new org.springframework.security.core.userdetails.User(
                            user.getUsername(),
                            user.getPassword(),
                            user.getRoles().stream()
                                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role.getCode()))
                                    .collect(Collectors.toList()));
                })
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/member/login",
                                "/member/login/",
                                "/member/password/forgot",
                                "/member/password/reset")
                        .permitAll()
                        .requestMatchers("/member/**").hasRole("MEMBER")
                        .anyRequest().authenticated())
                .securityContext(context -> context
                        .securityContextRepository(memberSecurityContextRepository))
                .exceptionHandling(ex -> ex.accessDeniedHandler((request, response, accessDeniedException) -> {
                    if (request.getRequestURI() != null && request.getRequestURI().startsWith("/member/api/")) {
                        String message;
                        String code;
                        if (accessDeniedException instanceof MissingCsrfTokenException) {
                            message = "缺少 CSRF token，請重新整理頁面後再試。";
                            code = "CSRF_MISSING";
                        } else if (accessDeniedException instanceof InvalidCsrfTokenException) {
                            message = "CSRF token 不一致或已過期，請重新整理頁面後再試。";
                            code = "CSRF_INVALID";
                        } else if (accessDeniedException instanceof CsrfException) {
                            message = "CSRF 驗證失敗，請重新整理頁面後再試。";
                            code = "CSRF_FAILED";
                        } else {
                            message = "沒有會員權限，請確認已使用會員帳號登入。";
                            code = "MEMBER_ACCESS_DENIED";
                        }
                        writeJsonError(response, HttpStatus.FORBIDDEN, code, message);
                        return;
                    }
                    response.sendError(HttpStatus.FORBIDDEN.value(), "Forbidden");
                }))
                // Keep CSRF enabled for member pages.
                // Only ignore non-sensitive heartbeat endpoint.
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository())
                        .ignoringRequestMatchers(
                                "/member/activity"))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(STANDARD_CSP))
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .preload(true)
                                .maxAgeInSeconds(31536000))
                        .frameOptions(frame -> frame.sameOrigin())
                        .referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .permissionsPolicyHeader(policy -> policy.policy("camera=(), microphone=(), geolocation=()")))
                .formLogin(login -> login
                        .loginPage("/member/login").permitAll()
                        .loginProcessingUrl("/member/login")
                        .failureHandler((request, response, exception) -> {
                            String username = request.getParameter("username");
                            String clientIp = getClientIp(request);
                            String returnTo = request.getParameter("returnTo");

                            var status = registerLoginFailure(
                                    SessionService.Realm.MEMBER,
                                    username,
                                    clientIp);
                            HttpSession session = request.getSession(true);
                            sessionService.applyFailureFeedback(session, SessionService.Realm.MEMBER, status);
                            response.sendRedirect(withReturnTo("/member/login?error", returnTo));
                        })
                        .successHandler((request, response, authentication) -> {
                            String username = authentication.getName();
                            String clientIp = getClientIp(request);
                            String returnTo = request.getParameter("returnTo");

                            // ✅ 帳號鎖定檢查已移至 userDetailsService()，這裡只檢查 IP 鎖定
                            // 檢查 IP 是否被鎖定
                            var ipStatus = loginAttemptService.getStatus(SessionService.Realm.MEMBER, clientIp);
                            if (ipStatus != null && ipStatus.locked()) {
                                HttpSession session = request.getSession(true);
                                sessionService.applyFailureFeedback(session, SessionService.Realm.MEMBER, ipStatus);
                                SecurityContextHolder.clearContext();
                                memberSecurityContextRepository.saveContext(
                                        SecurityContextHolder.createEmptyContext(), request, response);
                                session.removeAttribute(MEMBER_SECURITY_CONTEXT_KEY);
                                sessionService.clearAuthentication(session, SessionService.Realm.MEMBER);
                                response.sendRedirect(withReturnTo("/member/login?error", returnTo));
                                return;
                            }

                            HttpSession session = request.getSession(true);
                            loginAttemptService.registerSuccess(SessionService.Realm.MEMBER, username);
                            loginAttemptService.registerSuccess(SessionService.Realm.MEMBER, clientIp);
                            long credentialVersion = userDao.findMemberCredentialVersion(username).orElse(0L);
                            sessionService.establishSession(
                                    session,
                                    SessionService.Realm.MEMBER,
                                    credentialVersion);
                            sessionService.resetAttempts(session, SessionService.Realm.MEMBER);
                            refreshCsrfCookie(request, response);
                            handleMemberPostLogin(session, authentication);
                            String safeReturnTo = sanitizeReturnTo(returnTo);
                            response.sendRedirect(safeReturnTo != null ? safeReturnTo : "/member");
                        }))
                .logout(logout -> logout
                        .logoutUrl("/member/logout")
                        .invalidateHttpSession(false)
                        .logoutSuccessHandler((request, response, authentication) -> {
                            var session = request.getSession(false);
                            if (session != null) {
                                session.removeAttribute(MEMBER_SECURITY_CONTEXT_KEY);
                                sessionService.clearAuthentication(session, SessionService.Realm.MEMBER);
                                sessionService.resetAttempts(session, SessionService.Realm.MEMBER);
                            }
                            SecurityContextHolder.clearContext();
                            response.sendRedirect("/member/login");
                        })
                        .permitAll());
        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain defaultSecurityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/index.html", "/login", "/error",
                        "/css/**", "/js/**", "/images/**", "/favicon.ico",
                        "/webjars/**", "/assets/**")
                .permitAll()
                .requestMatchers("/api/auth/**").permitAll()
                .requestMatchers("/api/v1/auth/**").permitAll()
                .requestMatchers("/api/csrf").permitAll()
                .requestMatchers("/api/v1/csrf").permitAll()
                .requestMatchers(
                        "/live", "/ready",
                        "/api/live", "/api/ready", "/api/health",
                        "/api/v1/live", "/api/v1/ready", "/api/v1/health")
                .permitAll()
                .requestMatchers("/api/member/summary", "/api/v1/member/summary").permitAll()
                .requestMatchers("/api/guest/**", "/api/movies/**").permitAll()
                .requestMatchers("/api/v1/guest/**", "/api/v1/movies/**").permitAll()
                // SPA 深連結先放行到控制器層；其中 movies/checkout/orders 會在
                // SpaRouteGuardController 依會員 session 決定導回首頁或載入入口頁。
                .requestMatchers(SPA_CLIENT_ROUTE_PATTERNS).permitAll()
                .anyRequest().authenticated())
                // Only ignore CSRF for guest APIs used by the SPA without a token.
                // Keep CSRF enabled elsewhere to avoid widening the attack surface.
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository())
                        .ignoringRequestMatchers("/api/guest/**", "/api/v1/guest/**"));

        http.headers(headers -> headers
                .addHeaderWriter((request, response) -> {
                    response.setHeader("Content-Security-Policy", STANDARD_CSP);
                })
                .httpStrictTransportSecurity(hsts -> hsts
                        .includeSubDomains(true)
                        .preload(true)
                        .maxAgeInSeconds(31536000))
                .frameOptions(frame -> frame.sameOrigin())
                .referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .permissionsPolicyHeader(policy -> policy.policy("camera=(), microphone=(), geolocation=()")));
        return http.build();
    }

    private String getClientIp(HttpServletRequest request) {
        // Prefer remoteAddr to avoid trusting spoofable headers. If you deploy behind a reverse proxy,
        // configure Spring's forwarded header support so remoteAddr is the client IP.
        String ip = request.getRemoteAddr();
        return (ip == null || ip.isBlank()) ? "unknown" : ip;
    }

    private LoginAttemptService.LoginAttemptStatus registerLoginFailure(
            SessionService.Realm realm,
            String username,
            String clientIp) {
        LoginAttemptService.LoginAttemptStatus accountStatus = null;
        if (username != null && !username.isBlank()) {
            accountStatus = loginAttemptService.registerFailure(realm, username);
        }
        LoginAttemptService.LoginAttemptStatus ipStatus = loginAttemptService.registerFailure(realm, clientIp);
        return stricterStatus(accountStatus, ipStatus);
    }

    private static LoginAttemptService.LoginAttemptStatus stricterStatus(
            LoginAttemptService.LoginAttemptStatus first,
            LoginAttemptService.LoginAttemptStatus second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        boolean locked = first.locked() || second.locked();
        int remaining = Math.min(first.remainingAttempts(), second.remainingAttempts());
        java.time.Duration duration = first.lockDuration().compareTo(second.lockDuration()) >= 0
                ? first.lockDuration()
                : second.lockDuration();
        return new LoginAttemptService.LoginAttemptStatus(locked, remaining, duration);
    }

    static String sanitizeReturnTo(String returnTo) {
        if (returnTo == null) {
            return null;
        }
        String value = returnTo.trim();
        if (value.isBlank()) {
            return null;
        }
        if (!value.startsWith("/") || value.startsWith("//")) {
            return null;
        }
        if (value.indexOf('\\') >= 0 || value.chars().anyMatch(Character::isISOControl)) {
            return null;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.contains("%2f") || lower.contains("%5c")) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            if (uri.isAbsolute()
                    || uri.getRawAuthority() != null
                    || uri.getRawPath() == null
                    || !uri.getRawPath().startsWith("/")
                    || uri.getRawPath().startsWith("//")) {
                return null;
            }
            return value;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String withReturnTo(String baseUrl, String returnTo) {
        String safe = sanitizeReturnTo(returnTo);
        if (safe == null) {
            return baseUrl;
        }
        String glue = baseUrl.contains("?") ? "&" : "?";
        return baseUrl + glue + "returnTo=" + URLEncoder.encode(safe, StandardCharsets.UTF_8);
    }

    private static void writeJsonError(HttpServletResponse response, HttpStatus status, String code, String message)
            throws java.io.IOException {
        response.setStatus(status.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"status\":" + status.value()
                + ",\"code\":\"" + jsonEscape(code) + "\""
                + ",\"message\":\"" + jsonEscape(message) + "\"}");
    }

    private static String jsonEscape(String text) {
        if (text == null) {
            return "";
        }
        return text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private org.springframework.security.authorization.AuthorizationDecision hasMinimumLevel(
            Authentication authentication, int requiredLevel) {

        if (authentication == null || !authentication.isAuthenticated()) {
            return new org.springframework.security.authorization.AuthorizationDecision(false);
        }

        try {
            User user = userDao.findEmployeeByUsername(authentication.getName()).orElse(null);
            if (user == null || user.getRoles().isEmpty()) {
                return new org.springframework.security.authorization.AuthorizationDecision(false);
            }

            int userLevel = user.getRoles().stream()
                    .mapToInt(role -> role.getLevel())
                    .max()
                    .orElse(0);

            return new org.springframework.security.authorization.AuthorizationDecision(userLevel >= requiredLevel);
        } catch (Exception e) {
            return new org.springframework.security.authorization.AuthorizationDecision(false);
        }
    }

    private String determineEmployeeRedirectUrl(Authentication authentication) {
        try {
            User user = userDao.findEmployeeByUsername(authentication.getName()).orElse(null);
            if (user == null || user.getRoles().isEmpty()) {
                return "/employee";
            }

            int level = user.getRoles().stream()
                    .mapToInt(role -> role.getLevel())
                    .max()
                    .orElse(0);

            if (level >= 99) {
                return "/employee/admin/dashboard";
            } else if (level >= 30) {
                return "/employee/manager/dashboard";
            } else if (level >= 20) {
                return "/employee/it/dashboard";
            } else {
                return "/employee";  // 基本員工導向 /employee
            }
        } catch (Exception e) {
            return "/employee";
        }
    }

    private void handleMemberPostLogin(HttpSession session, Authentication authentication) {
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService == null) {
            return;
        }

        if (!hasAuthority(authentication.getAuthorities(), "ROLE_MEMBER")) {
            return;
        }

        @SuppressWarnings("unchecked")
        Set<String> watchlist = (Set<String>) session.getAttribute(sessionService.guestWatchlistKey());
        if (watchlist != null && !watchlist.isEmpty()) {
            userService.mergeGuestWatchlistIntoUser(authentication.getName(), watchlist);
            session.removeAttribute(sessionService.guestWatchlistKey());
        }
    }

    private org.springframework.security.authorization.AuthorizationDecision hasCurrentEmployeeRole(
            Authentication authentication, String requiredRole) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return new org.springframework.security.authorization.AuthorizationDecision(false);
        }
        try {
            User user = userDao.findEmployeeByUsername(authentication.getName()).orElse(null);
            boolean granted = user != null && user.getRoles().stream()
                    .anyMatch(role -> requiredRole.equalsIgnoreCase(role.getCode()));
            return new org.springframework.security.authorization.AuthorizationDecision(granted);
        } catch (Exception ex) {
            return new org.springframework.security.authorization.AuthorizationDecision(false);
        }
    }

    private void refreshCsrfCookie(HttpServletRequest request, HttpServletResponse response) {
        CookieCsrfTokenRepository repo = csrfTokenRepository();
        repo.saveToken(repo.generateToken(request), request, response);
    }

    private boolean hasAuthority(java.util.Collection<? extends GrantedAuthority> authorities, String code) {
        if (authorities == null) {
            return false;
        }
        return authorities.stream()
                .anyMatch(granted -> code.equalsIgnoreCase(granted.getAuthority()));
    }
}
