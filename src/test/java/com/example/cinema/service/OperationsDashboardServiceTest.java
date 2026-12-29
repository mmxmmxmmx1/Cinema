package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessResourceFailureException;

import com.example.cinema.exception.ServiceUnavailableException;

@ExtendWith(MockitoExtension.class)
@DisplayName("營運儀表板指標")
class OperationsDashboardServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("上座率應以售出票數除以有效場次座位，尖峰應以放映時間計算")
    void shouldUseTicketCapacityAndShowStartForManagerMetrics() {
        when(jdbcTemplate.queryForObject(anyString(), org.mockito.ArgumentMatchers.<Object[]>any(), eq(Integer.class)))
                .thenReturn(42, 3, 2, 5);
        when(jdbcTemplate.queryForObject(
                anyString(), org.mockito.ArgumentMatchers.<Object[]>any(), eq(String.class))).thenReturn("20:40");
        OperationsDashboardService service = new OperationsDashboardService(jdbcTemplate, 15, 30);

        OperationsDashboardService.ManagerDashboardMetrics metrics = service.managerMetrics();

        assertEquals(42, metrics.occupancyRate());
        assertEquals("20:40", metrics.peakTime());
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(jdbcTemplate, org.mockito.Mockito.atLeast(5))
                .queryForObject(
                        sqlCaptor.capture(),
                        org.mockito.ArgumentMatchers.<Object[]>any(),
                        org.mockito.ArgumentMatchers.<Class<?>>any());
        List<String> sql = sqlCaptor.getAllValues();
        assertTrue(sql.get(0).contains("COUNT(*) * 96"));
        assertTrue(sql.get(0).contains("mc.movie_id = ms.movie_id"));
        assertTrue(sql.get(0).contains("mt.show_start_at >= ?"));
        assertTrue(sql.get(1).contains("DATE_FORMAT(mt.show_start_at"));
        assertFalse(sql.get(1).contains("DATE_FORMAT(paid_at"));
    }

    @Test
    @DisplayName("正式模式資料庫失敗時不得將指標假裝成零")
    void shouldFailClosedWhenMetricsCannotBeLoaded() {
        when(jdbcTemplate.queryForObject(anyString(), org.mockito.ArgumentMatchers.<Object[]>any(), eq(Integer.class)))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        OperationsDashboardService service = new OperationsDashboardService(jdbcTemplate, 15, 30, false);

        assertThrows(ServiceUnavailableException.class, service::managerMetrics);
    }
}
