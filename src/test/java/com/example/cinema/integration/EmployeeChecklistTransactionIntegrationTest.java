package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.example.cinema.dao.EmployeeChecklistDao;
import com.example.cinema.service.EmployeeChecklistService;
import com.example.cinema.service.EmployeeChecklistService.ChecklistEntryCommand;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("員工影廳檢查表交易整合測試")
class EmployeeChecklistTransactionIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmployeeChecklistService employeeChecklistService;

    @MockitoSpyBean
    private EmployeeChecklistDao employeeChecklistDao;

    @BeforeEach
    void setUpSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS auditorium_checklist");
        jdbcTemplate.execute(
                "CREATE TABLE auditorium_checklist (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "check_date DATE NOT NULL, " +
                        "auditorium VARCHAR(100) NOT NULL, " +
                        "item_code VARCHAR(50) NOT NULL, " +
                        "item_label VARCHAR(100) NOT NULL, " +
                        "checked TINYINT NOT NULL DEFAULT 0, " +
                        "note VARCHAR(255), " +
                        "updated_by VARCHAR(100) NOT NULL, " +
                        "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (check_date, auditorium, item_code))");
    }

    @Test
    @DisplayName("第二筆資料庫寫入失敗時第一筆也必須回滾")
    void shouldRollbackWholeBatchWhenOneWriteFails() {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 2) {
                throw new DataAccessResourceFailureException("simulated database failure");
            }
            return invocation.callRealMethod();
        }).when(employeeChecklistDao).upsertChecklistEntry(
                any(LocalDate.class),
                anyString(),
                anyString(),
                anyString(),
                anyBoolean(),
                anyString(),
                anyString(),
                any(Instant.class));

        List<ChecklistEntryCommand> commands = List.of(
                new ChecklistEntryCommand("1號廳", "SCREEN", "螢幕與投影", true, "正常"),
                new ChecklistEntryCommand("1號廳", "AUDIO", "音響測試", true, "正常"));

        assertThrows(DataAccessResourceFailureException.class, () -> employeeChecklistService.saveChecklist(
                LocalDate.of(2026, 2, 12),
                "employee",
                Set.of("1號廳"),
                commands));

        Integer rowCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auditorium_checklist", Integer.class);
        assertEquals(0, rowCount);
    }
}
