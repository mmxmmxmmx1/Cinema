package com.example.cinema.controller;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import com.example.cinema.service.MemberNotificationService;

import jakarta.servlet.http.HttpServletRequest;

@ControllerAdvice(assignableTypes = {
        MemberHomeController.class,
        MemberNotificationPageController.class,
        MemberOrdersPageController.class,
        MemberPasswordController.class,
        MemberPointsPageController.class
})
public class MemberPageModelAdvice {

    private final ObjectProvider<MemberNotificationService> notificationServiceProvider;

    public MemberPageModelAdvice(ObjectProvider<MemberNotificationService> notificationServiceProvider) {
        this.notificationServiceProvider = notificationServiceProvider;
    }

    @ModelAttribute
    public void addMemberNavigation(
            Authentication authentication,
            HttpServletRequest request,
            Model model) {
        String path = requestPath(request);
        model.addAttribute("memberCurrentPath", path);
        model.addAttribute("memberUnreadCount", unreadCount(authentication));
    }

    private int unreadCount(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getAuthorities().stream()
                        .noneMatch(authority -> "ROLE_MEMBER".equals(authority.getAuthority()))) {
            return 0;
        }

        MemberNotificationService service = notificationServiceProvider.getIfAvailable();
        if (service == null) {
            return 0;
        }
        try {
            return Math.max(0, service.unreadCount(authentication.getName()));
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static String requestPath(HttpServletRequest request) {
        String uri = request == null ? null : request.getRequestURI();
        if (uri == null || uri.isBlank()) {
            return "/member";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}
