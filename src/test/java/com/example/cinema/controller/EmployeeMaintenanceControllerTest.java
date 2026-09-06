package com.example.cinema.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.cinema.dto.MaintenanceRequestSummary;
import com.example.cinema.model.Movie;
import com.example.cinema.model.Showtime;
import com.example.cinema.service.MaintenanceRequestService;
import com.example.cinema.service.MovieService;

@WebMvcTest(EmployeeMaintenanceController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("維修申請控制器")
class EmployeeMaintenanceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MaintenanceRequestService maintenanceRequestService;

    @MockitoBean
    private MovieService movieService;

    @Test
    @DisplayName("GET /employee/maintenance 應顯示申請頁")
    void shouldRenderMaintenancePage() throws Exception {
        when(movieService.getMovies()).thenReturn(List.of(
                new Movie("mv-01", "測試", "", "", "", List.of(new Showtime("st1", "10:00", 120, "1號廳")))));
        when(maintenanceRequestService.listRecent(50)).thenReturn(List.of());

        mockMvc.perform(get("/employee/maintenance"))
                .andExpect(status().isOk())
                .andExpect(view().name("employee-maintenance"))
                .andExpect(model().attributeExists("halls"));
    }

    @Test
    @DisplayName("維修頁應以中文顯示所有優先等級與狀態")
    void shouldRenderPriorityAndStatusLabelsInChinese() throws Exception {
        when(movieService.getMovies()).thenReturn(List.of());
        when(maintenanceRequestService.listRecent(50)).thenReturn(List.of(
                summary(1L, "LOW", "OPEN"),
                summary(2L, "MEDIUM", "IN_PROGRESS"),
                summary(3L, "HIGH", "RESOLVED"),
                summary(4L, "URGENT", "CLOSED"),
                summary(5L, "HIGH", "CANCELLED")));

        mockMvc.perform(get("/employee/maintenance"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("優先等級"),
                        org.hamcrest.Matchers.containsString(">低</option>"),
                        org.hamcrest.Matchers.containsString(">中</option>"),
                        org.hamcrest.Matchers.containsString(">高</option>"),
                        org.hamcrest.Matchers.containsString(">緊急</option>"),
                        org.hamcrest.Matchers.containsString(">待處理</span>"),
                        org.hamcrest.Matchers.containsString(">處理中</span>"),
                        org.hamcrest.Matchers.containsString(">已解決</span>"),
                        org.hamcrest.Matchers.containsString(">已結案</span>"),
                        org.hamcrest.Matchers.containsString(">已取消</span>"),
                        org.hamcrest.Matchers.containsString(">開始處理</option>"),
                        org.hamcrest.Matchers.containsString(">標記為已解決</option>"),
                        org.hamcrest.Matchers.containsString(">完成並結案</option>"),
                        org.hamcrest.Matchers.containsString(">重新開啟處理</option>"),
                        org.hamcrest.Matchers.containsString(">取消申請</option>"),
                        org.hamcrest.Matchers.containsString("無可用更新"))));
    }

    @Test
    @DisplayName("POST /employee/maintenance 應送出並回傳追蹤編號")
    void shouldSubmitMaintenanceRequest() throws Exception {
        when(maintenanceRequestService.createRequest(any(), any(), any(), any(), any()))
                .thenReturn("MR-20260212-00001");

        mockMvc.perform(post("/employee/maintenance")
                        .with(csrf())
                        .param("auditorium", "1號廳")
                        .param("title", "冷氣異常")
                        .param("description", "溫度過高")
                        .param("priority", "HIGH"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/employee/maintenance"))
                .andExpect(flash().attributeExists("success"));
    }

    @Test
    @DisplayName("POST /employee/maintenance/{id}/status 應更新狀態")
    void shouldUpdateMaintenanceStatus() throws Exception {
        doNothing().when(maintenanceRequestService).updateStatus(anyLong(), any(), any(), any(), any());

        mockMvc.perform(post("/employee/maintenance/1/status")
                        .with(csrf())
                        .param("status", "IN_PROGRESS")
                        .param("assignee", "it01")
                        .param("resolutionNote", "開始處理"))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/employee/maintenance"))
                .andExpect(flash().attributeExists("success"));
    }

    private static MaintenanceRequestSummary summary(long id, String priority, String status) {
        Instant now = Instant.parse("2026-02-12T06:00:00Z");
        return new MaintenanceRequestSummary(
                id,
                "MR-20260212-" + String.format("%05d", id),
                "emp01",
                "it01",
                "1號廳",
                "測試維修申請",
                priority,
                status,
                now,
                now,
                null,
                null,
                null,
                "",
                "");
    }
}
