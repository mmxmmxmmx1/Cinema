package com.example.cinema.controller;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.cinema.config.SecurityConfig;
import com.example.cinema.exception.UserRegistrationException;
import com.example.cinema.exception.RateLimitExceededException;
import com.example.cinema.service.ApiRateLimitService;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.SessionService.Realm;
import com.example.cinema.service.UserService;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpServletRequest;

import java.time.Duration;
import java.util.Locale;

@Controller
@RequestMapping("/member/password")
public class MemberPasswordController {

    private final UserService userService;
    private final SessionService sessionService;
    private final ApiRateLimitService apiRateLimitService;
    private final int forgotLimitPerMinute;
    private final int resetLimitPerMinute;
    private final boolean resetTokenDisplayEnabled;

    public MemberPasswordController(
            UserService userService,
            SessionService sessionService,
            ApiRateLimitService apiRateLimitService,
            @Value("${app.rate-limit.password-forgot-per-minute:5}") int forgotLimitPerMinute,
            @Value("${app.rate-limit.password-reset-per-minute:10}") int resetLimitPerMinute,
            @Value("${app.security.password-reset-token-display-enabled:false}") boolean resetTokenDisplayEnabled) {
        this.userService = userService;
        this.sessionService = sessionService;
        this.apiRateLimitService = apiRateLimitService;
        this.forgotLimitPerMinute = Math.max(1, forgotLimitPerMinute);
        this.resetLimitPerMinute = Math.max(1, resetLimitPerMinute);
        this.resetTokenDisplayEnabled = resetTokenDisplayEnabled;
    }

    @GetMapping("/forgot")
    public String forgotPage(
            @RequestParam(name = "username", required = false) String username,
        Model model) {
        model.addAttribute("username", username == null ? "" : username.trim());
        model.addAttribute("resetTokenDisplayEnabled", resetTokenDisplayEnabled);
        return "member-password-forgot";
    }

    @PostMapping("/forgot")
    public String issueResetToken(
            @RequestParam("username") String username,
            HttpServletRequest request,
            RedirectAttributes redirectAttributes) {
        String safeUsername = username == null ? "" : username.trim();
        try {
            checkPublicPasswordRateLimit("password-forgot", safeUsername, request, forgotLimitPerMinute);
            String token = userService.issueMemberPasswordResetToken(safeUsername);
            redirectAttributes.addFlashAttribute("success", "若帳號存在，已建立 15 分鐘內有效的重設碼。");
            if (resetTokenDisplayEnabled && token != null) {
                // Local demo mode has no email/SMS provider; production never exposes this token.
                redirectAttributes.addFlashAttribute("demoToken", token);
            }
            return "redirect:/member/password/reset?username=" + safeUsername;
        } catch (RateLimitExceededException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
            return "redirect:/member/password/forgot";
        } catch (UserRegistrationException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
            return "redirect:/member/password/forgot";
        } catch (Exception ex) {
            redirectAttributes.addFlashAttribute("error", "重設碼建立失敗，請稍後再試。");
            return "redirect:/member/password/forgot";
        }
    }

    @GetMapping("/reset")
    public String resetPage(
            @RequestParam(name = "username", required = false) String username,
            @RequestParam(name = "token", required = false) String token,
            Model model) {
        model.addAttribute("username", username == null ? "" : username.trim());
        model.addAttribute("token", token == null ? "" : token.trim());
        return "member-password-reset";
    }

    @PostMapping("/reset")
    public String resetPassword(
            @RequestParam("username") String username,
            @RequestParam("token") String token,
            @RequestParam("newPassword") String newPassword,
            @RequestParam("confirmPassword") String confirmPassword,
            HttpServletRequest request,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        String safeUsername = username == null ? "" : username.trim();
        try {
            checkPublicPasswordRateLimit("password-reset", safeUsername, request, resetLimitPerMinute);
        } catch (RateLimitExceededException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
            return "redirect:/member/password/reset?username=" + safeUsername;
        }
        if (!newPassword.equals(confirmPassword)) {
            redirectAttributes.addFlashAttribute("error", "新密碼與確認密碼不一致。");
            return "redirect:/member/password/reset?username=" + safeUsername;
        }

        try {
            userService.resetMemberPasswordWithToken(safeUsername, token, newPassword);
            clearMemberAuthentication(session);
            redirectAttributes.addFlashAttribute("success", "密碼重設成功，請使用新密碼登入。");
            return "redirect:/member/login";
        } catch (UserRegistrationException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
            return "redirect:/member/password/reset?username=" + safeUsername;
        } catch (Exception ex) {
            redirectAttributes.addFlashAttribute("error", "密碼重設失敗，請稍後再試。");
            return "redirect:/member/password/reset?username=" + safeUsername;
        }
    }

    @GetMapping("/change")
    public String changePage() {
        return "member-password-change";
    }

    @PostMapping("/change")
    public String changePassword(
            Authentication authentication,
            HttpSession session,
            @RequestParam("currentPassword") String currentPassword,
            @RequestParam("newPassword") String newPassword,
            @RequestParam("confirmPassword") String confirmPassword,
            RedirectAttributes redirectAttributes) {
        Authentication auth = authentication != null
                ? authentication
                : SecurityContextHolder.getContext().getAuthentication();
        if (auth == null && session != null) {
            Object securityContext = session.getAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY);
            if (securityContext instanceof SecurityContext context) {
                auth = context.getAuthentication();
            }
        }
        String username = auth == null ? null : auth.getName();
        if (username == null || username.isBlank()) {
            redirectAttributes.addFlashAttribute("error", "請先登入會員帳號。");
            return "redirect:/member/login";
        }
        if (!newPassword.equals(confirmPassword)) {
            redirectAttributes.addFlashAttribute("error", "新密碼與確認密碼不一致。");
            return "redirect:/member/password/change";
        }

        try {
            userService.changeMemberPassword(username, currentPassword, newPassword);
            clearMemberAuthentication(session);
            redirectAttributes.addFlashAttribute("success", "密碼已更新，請以新密碼重新登入。");
            return "redirect:/member/login";
        } catch (UserRegistrationException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
            return "redirect:/member/password/change";
        } catch (Exception ex) {
            redirectAttributes.addFlashAttribute("error", "密碼更新失敗，請稍後再試。");
            return "redirect:/member/password/change";
        }
    }

    private void clearMemberAuthentication(HttpSession session) {
        if (session != null) {
            session.removeAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY);
            sessionService.clearAuthentication(session, Realm.MEMBER);
            sessionService.resetAttempts(session, Realm.MEMBER);
        }
        SecurityContextHolder.clearContext();
    }

    private void checkPublicPasswordRateLimit(
            String action,
            String username,
            HttpServletRequest request,
            int limitPerMinute) {
        String ip = request == null || request.getRemoteAddr() == null || request.getRemoteAddr().isBlank()
                ? "unknown-ip"
                : request.getRemoteAddr().trim();
        apiRateLimitService.check(action + "-ip", ip, limitPerMinute, Duration.ofMinutes(1));
        if (username != null && !username.isBlank()) {
            apiRateLimitService.check(
                    action + "-account",
                    username.trim().toLowerCase(Locale.ROOT),
                    limitPerMinute,
                    Duration.ofMinutes(1));
        }
    }
}
