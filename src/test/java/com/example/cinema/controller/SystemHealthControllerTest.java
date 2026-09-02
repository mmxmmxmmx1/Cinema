package com.example.cinema.controller;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.cinema.service.SystemHealthService;

@WebMvcTest(SystemHealthController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("系統健康端點")
class SystemHealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SystemHealthService systemHealthService;

    @Test
    @DisplayName("存活探針不應查詢資料庫")
    void shouldReturnUpWithoutCheckingDatabaseForLiveness() throws Exception {
        mockMvc.perform(get("/live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.db").doesNotExist());

        verifyNoInteractions(systemHealthService);
    }

    @Test
    @DisplayName("資料庫正常時應回 200/UP")
    void shouldReturnUpWhenDatabaseIsAvailable() throws Exception {
        when(systemHealthService.databaseStatus()).thenReturn("UP");

        mockMvc.perform(get("/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.db").value("UP"));
    }

    @Test
    @DisplayName("資料庫異常時應回 503/DOWN")
    void shouldReturnDownWhenDatabaseIsUnavailable() throws Exception {
        when(systemHealthService.databaseStatus()).thenReturn("DOWN");

        mockMvc.perform(get("/api/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.db").value("DOWN"));
    }
}
