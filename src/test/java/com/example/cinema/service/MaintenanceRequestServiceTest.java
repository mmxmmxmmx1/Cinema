package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
@DisplayName("維修申請服務")
class MaintenanceRequestServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("狀態已被其他請求更新時應拒絕覆寫")
    void shouldRejectStaleStatusTransition() {
        when(jdbcTemplate.queryForMap(any(String.class), eq(7L)))
                .thenReturn(Map.of("id", 7L, "status", "OPEN"));
        when(jdbcTemplate.update(
                contains("WHERE id = ? AND status = ?"),
                eq("it01"),
                eq(7L),
                eq("OPEN")))
                .thenReturn(0);
        MaintenanceRequestService service = new MaintenanceRequestService(jdbcTemplate);

        assertThrows(
                IllegalStateException.class,
                () -> service.updateStatus(7L, "emp01", "IN_PROGRESS", "it01", ""));
        verify(jdbcTemplate).update(
                contains("WHERE id = ? AND status = ?"),
                eq("it01"),
                eq(7L),
                eq("OPEN"));
    }
}
