package com.example.cinema.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.cinema.service.MemberLoyaltyService;
import com.example.cinema.service.MemberNotificationService;
import com.example.cinema.service.MemberOrderQueryService;
import com.example.cinema.service.SessionService;
import com.example.cinema.service.SessionService.Realm;

@WebMvcTest(MemberHomeController.class)
@AutoConfigureMockMvc
@Import(PageSessionSupport.class)
class MemberHomeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemberLoyaltyService memberLoyaltyService;

    @MockitoBean
    private MemberOrderQueryService memberOrderQueryService;

    @MockitoBean
    private MemberNotificationService memberNotificationService;

    @MockitoBean
    private SessionService sessionService;

    @Test
    void memberPageShouldNotShowOrderErrorWhenOnlyPointsLookupFails() throws Exception {
        when(sessionService.isAuthenticated(any(), eq(Realm.MEMBER))).thenReturn(true);
        when(memberLoyaltyService.currentPoints("test123"))
                .thenThrow(new RuntimeException("point-balance-row-missing"));
        when(memberOrderQueryService.listActiveOrders("test123", 5)).thenReturn(List.of());
        when(memberOrderQueryService.listHistoryOrders("test123", 5)).thenReturn(List.of());
        when(memberOrderQueryService.listUpcomingBookings("test123", 1)).thenReturn(List.of());
        when(memberNotificationService.listForMember("test123", 5)).thenReturn(List.of());
        when(memberNotificationService.unreadCount("test123")).thenReturn(0);

        mockMvc.perform(get("/member").with(user("test123").roles("MEMBER")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("member"))
                .andExpect(model().attribute("memberPoints", 0))
                .andExpect(model().attributeDoesNotExist("orderLoadError"));
    }

    @Test
    void memberPageShouldShowFriendlyOrderErrorWhenOrderLookupFails() throws Exception {
        when(sessionService.isAuthenticated(any(), eq(Realm.MEMBER))).thenReturn(true);
        when(memberLoyaltyService.currentPoints("test123")).thenReturn(0);
        when(memberOrderQueryService.listActiveOrders("test123", 5))
                .thenThrow(new RuntimeException("db down"));
        when(memberNotificationService.listForMember("test123", 5)).thenReturn(List.of());
        when(memberNotificationService.unreadCount("test123")).thenReturn(0);

        mockMvc.perform(get("/member").with(user("test123").roles("MEMBER")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("member"))
                .andExpect(model().attribute("orderLoadError", "訂單暫時無法顯示，請稍後再試。"));
    }

    @Test
    void memberActivityShouldRefreshOnlyAnAuthenticatedSession() throws Exception {
        MockHttpSession session = new MockHttpSession();
        when(sessionService.isAuthenticated(session, Realm.MEMBER)).thenReturn(true);

        mockMvc.perform(post("/member/activity")
                        .session(session)
                        .with(user("test123").roles("MEMBER"))
                        .with(csrf()))
                .andExpect(status().isNoContent());

        verify(sessionService).updateLastActivity(session, Realm.MEMBER);
    }

    @Test
    void memberActivityShouldRejectAnExpiredSession() throws Exception {
        MockHttpSession session = new MockHttpSession();
        when(sessionService.isAuthenticated(session, Realm.MEMBER)).thenReturn(false);

        mockMvc.perform(post("/member/activity")
                        .session(session)
                        .with(user("test123").roles("MEMBER"))
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        verify(sessionService, never()).updateLastActivity(any(), eq(Realm.MEMBER));
    }
}
