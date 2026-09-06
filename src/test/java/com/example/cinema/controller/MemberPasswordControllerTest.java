package com.example.cinema.controller;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import com.example.cinema.config.SecurityConfig;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.ApiRateLimitService;
import com.example.cinema.service.SessionService.Realm;
import com.example.cinema.service.UserService;
import com.example.cinema.exception.RateLimitExceededException;

import java.time.Duration;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;

@WebMvcTest(value = MemberPasswordController.class,
        properties = "app.security.password-reset-token-display-enabled=true")
@AutoConfigureMockMvc(addFilters = false)
@Import(SessionService.class)
@DisplayName("會員密碼流程控制器")
class MemberPasswordControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private ApiRateLimitService apiRateLimitService;

    @Autowired
    private SessionService sessionService;

    @Test
    @DisplayName("GET /member/password/forgot 應顯示忘記密碼頁")
    void shouldRenderForgotPage() throws Exception {
        mockMvc.perform(get("/member/password/forgot"))
                .andExpect(status().isOk())
                .andExpect(view().name("member-password-forgot"));
    }

    @Test
    @DisplayName("POST /member/password/forgot 應建立重設碼並導向 reset")
    void shouldIssueResetToken() throws Exception {
        when(userService.issueMemberPasswordResetToken("member01")).thenReturn("ABC123XYZ9");

        mockMvc.perform(post("/member/password/forgot")
                        .with(csrf())
                        .param("username", "member01"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/password/reset?username=member01"))
                .andExpect(flash().attributeExists("success"))
                .andExpect(flash().attribute("demoToken", "ABC123XYZ9"));
    }

    @Test
    @DisplayName("正式模式不得把有效重設碼放入回應")
    void shouldNotExposeResetTokenWhenDisplayIsDisabled() throws Exception {
        MemberPasswordController productionController = new MemberPasswordController(
                userService,
                sessionService,
                apiRateLimitService,
                5,
                10,
                false);
        MockMvc productionMockMvc = MockMvcBuilders.standaloneSetup(productionController).build();
        when(userService.issueMemberPasswordResetToken("member01")).thenReturn("secret-reset-token");

        var result = productionMockMvc.perform(post("/member/password/forgot")
                        .param("username", "member01"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("success"))
                .andReturn();

        assertNull(result.getFlashMap().get("demoToken"));
    }

    @Test
    @DisplayName("忘記密碼超過限制時不得建立重設碼")
    void shouldRateLimitForgotPassword() throws Exception {
        doThrow(new RateLimitExceededException("操作過於頻繁，請稍後再試。"))
                .when(apiRateLimitService)
                .check(eq("password-forgot-ip"), anyString(), anyInt(), any(Duration.class));

        mockMvc.perform(post("/member/password/forgot")
                        .with(csrf())
                        .param("username", "member01"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/password/forgot"))
                .andExpect(flash().attribute("error", "操作過於頻繁，請稍後再試。"));

        verify(userService, never()).issueMemberPasswordResetToken(anyString());
    }

    @Test
    @DisplayName("重設密碼超過 IP 限制時不得驗證重設碼")
    void shouldRateLimitPasswordResetByIp() throws Exception {
        doThrow(new RateLimitExceededException("操作過於頻繁，請稍後再試。"))
                .when(apiRateLimitService)
                .check(eq("password-reset-ip"), anyString(), anyInt(), any(Duration.class));

        mockMvc.perform(post("/member/password/reset")
                        .with(csrf())
                        .param("username", "member01")
                        .param("token", "ABCDE12345")
                        .param("newPassword", "1234")
                        .param("confirmPassword", "1234"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/password/reset?username=member01"))
                .andExpect(flash().attribute("error", "操作過於頻繁，請稍後再試。"));

        verify(userService, never()).resetMemberPasswordWithToken(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("重設密碼超過帳號限制時不得驗證重設碼")
    void shouldRateLimitPasswordResetByAccount() throws Exception {
        doThrow(new RateLimitExceededException("操作過於頻繁，請稍後再試。"))
                .when(apiRateLimitService)
                .check(eq("password-reset-account"), eq("member01"), anyInt(), any(Duration.class));

        mockMvc.perform(post("/member/password/reset")
                        .with(csrf())
                        .param("username", "member01")
                        .param("token", "ABCDE12345")
                        .param("newPassword", "1234")
                        .param("confirmPassword", "1234"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/password/reset?username=member01"))
                .andExpect(flash().attribute("error", "操作過於頻繁，請稍後再試。"));

        verify(userService, never()).resetMemberPasswordWithToken(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("POST /member/password/reset 密碼不一致時應回錯")
    void shouldRejectResetWhenConfirmMismatch() throws Exception {
        mockMvc.perform(post("/member/password/reset")
                        .with(csrf())
                        .param("username", "member01")
                        .param("token", "ABCDE12345")
                        .param("newPassword", "1234")
                        .param("confirmPassword", "5678"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/password/reset?username=member01"))
                .andExpect(flash().attribute("error", "新密碼與確認密碼不一致。"));
    }

    @Test
    @DisplayName("POST /member/password/reset 成功時應導回登入頁")
    void shouldResetPassword() throws Exception {
        doNothing().when(userService).resetMemberPasswordWithToken("member01", "ABCDE12345", "1234");

        mockMvc.perform(post("/member/password/reset")
                        .with(csrf())
                        .param("username", "member01")
                        .param("token", "ABCDE12345")
                        .param("newPassword", "1234")
                        .param("confirmPassword", "1234"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/login"))
                .andExpect(flash().attributeExists("success"));
    }

    @Test
    @DisplayName("POST /member/password/change 成功時應導回登入頁")
    void shouldChangePassword() throws Exception {
        doNothing().when(userService).changeMemberPassword("test123", "old1234", "new1234");
        MockHttpSession session = authenticatedMemberSession("test123");
        Object employeeContextMarker = new Object();
        session.setAttribute(SecurityConfig.EMPLOYEE_SECURITY_CONTEXT_KEY, employeeContextMarker);

        mockMvc.perform(post("/member/password/change")
                        .session(session)
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                "test123",
                                "N/A",
                                AuthorityUtils.createAuthorityList("ROLE_MEMBER"))))
                        .with(csrf())
                        .param("currentPassword", "old1234")
                        .param("newPassword", "new1234")
                        .param("confirmPassword", "new1234"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/login"))
                .andExpect(flash().attributeExists("success"));

        verify(userService).changeMemberPassword("test123", "old1234", "new1234");
        assertNull(session.getAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY));
        assertNull(session.getAttribute("memberAuthenticated"));
        assertNull(session.getAttribute("memberAccessToken"));
        assertNotNull(session.getAttribute(SecurityConfig.EMPLOYEE_SECURITY_CONTEXT_KEY));
    }

    private MockHttpSession authenticatedMemberSession(String username) {
        MockHttpSession session = new MockHttpSession();
        sessionService.establishSession(session, Realm.MEMBER);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                username,
                "N/A",
                AuthorityUtils.createAuthorityList("ROLE_MEMBER")));
        session.setAttribute(SecurityConfig.MEMBER_SECURITY_CONTEXT_KEY, context);
        return session;
    }
}
