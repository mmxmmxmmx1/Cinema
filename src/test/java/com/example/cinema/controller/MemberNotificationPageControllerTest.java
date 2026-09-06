package com.example.cinema.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.cinema.service.MemberNotificationService;

@WebMvcTest(value = MemberNotificationPageController.class,
        properties = "app.notification.retention-days=45")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("會員通知頁面控制器")
class MemberNotificationPageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemberNotificationService memberNotificationService;

    @Test
    @DisplayName("通知保留期限應只顯示在通知頁並採用系統設定")
    void shouldRenderConfiguredNotificationRetentionNotice() throws Exception {
        when(memberNotificationService.listForMember(
                nullable(String.class), anyInt(), nullable(String.class), nullable(Boolean.class)))
                .thenReturn(List.of());

        mockMvc.perform(get("/member/notifications").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("member-notifications"))
                .andExpect(model().attribute("notificationRetentionDays", 45))
                .andExpect(content().string(containsString("站內通知只保留最近 45 天")))
                .andExpect(content().string(containsString("訂單紀錄不受此限制")));
    }
}
