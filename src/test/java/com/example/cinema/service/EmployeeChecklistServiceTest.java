package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDate;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.cinema.dao.EmployeeChecklistDao;
import com.example.cinema.service.EmployeeChecklistService.ChecklistEntryCommand;

@ExtendWith(MockitoExtension.class)
@DisplayName("員工影廳檢查表服務")
class EmployeeChecklistServiceTest {

    private static final LocalDate CHECK_DATE = LocalDate.of(2026, 2, 12);
    private static final Set<String> ALLOWED_AUDITORIUMS = Set.of("1號廳", "2號廳");

    @Mock
    private EmployeeChecklistDao employeeChecklistDao;

    @InjectMocks
    private EmployeeChecklistService employeeChecklistService;

    @Test
    @DisplayName("儲存前應套用可信任標籤並限制備註長度")
    void shouldCanonicalizeValidatedCommandBeforeSaving() {
        String longNote = "x".repeat(300);

        int saved = employeeChecklistService.saveChecklist(
                CHECK_DATE,
                " employee ",
                ALLOWED_AUDITORIUMS,
                List.of(new ChecklistEntryCommand(" 1號廳 ", "SCREEN", "偽造標籤", true, longNote)));

        assertEquals(1, saved);
        verify(employeeChecklistDao).upsertChecklistEntry(
                eq(CHECK_DATE),
                eq("1號廳"),
                eq("SCREEN"),
                eq("螢幕與投影"),
                eq(true),
                eq("x".repeat(255)),
                eq("employee"),
                org.mockito.ArgumentMatchers.any(Instant.class));
    }

    @Test
    @DisplayName("包含未知項目時應在寫入任何資料前拒絕整批")
    void shouldRejectUnknownItemBeforeWritingAnything() {
        List<ChecklistEntryCommand> commands = List.of(
                new ChecklistEntryCommand("1號廳", "SCREEN", "螢幕與投影", true, "正常"),
                new ChecklistEntryCommand("1號廳", "UNKNOWN", "未知", false, ""));

        assertThrows(IllegalArgumentException.class, () -> employeeChecklistService.saveChecklist(
                CHECK_DATE,
                "employee",
                ALLOWED_AUDITORIUMS,
                commands));

        verifyNoInteractions(employeeChecklistDao);
    }

    @Test
    @DisplayName("不在目前場次中的影廳應被拒絕")
    void shouldRejectAuditoriumOutsideWhitelist() {
        List<ChecklistEntryCommand> commands = List.of(
                new ChecklistEntryCommand("99號廳", "SCREEN", "螢幕與投影", true, ""));

        assertThrows(IllegalArgumentException.class, () -> employeeChecklistService.saveChecklist(
                CHECK_DATE,
                "employee",
                ALLOWED_AUDITORIUMS,
                commands));

        verifyNoInteractions(employeeChecklistDao);
    }

    @Test
    @DisplayName("同一影廳的重複項目應被拒絕")
    void shouldRejectDuplicateItemWithinBatch() {
        ChecklistEntryCommand command = new ChecklistEntryCommand(
                "1號廳", "SCREEN", "螢幕與投影", true, "");

        assertThrows(IllegalArgumentException.class, () -> employeeChecklistService.saveChecklist(
                CHECK_DATE,
                "employee",
                ALLOWED_AUDITORIUMS,
                List.of(command, command)));

        verifyNoInteractions(employeeChecklistDao);
    }

    @Test
    @DisplayName("超過批次上限時應在寫入前拒絕")
    void shouldRejectOversizedBatch() {
        ChecklistEntryCommand command = new ChecklistEntryCommand(
                "1號廳", "SCREEN", "螢幕與投影", true, "");
        List<ChecklistEntryCommand> commands = Collections.nCopies(
                EmployeeChecklistService.MAX_BATCH_SIZE + 1,
                command);

        assertThrows(IllegalArgumentException.class, () -> employeeChecklistService.saveChecklist(
                CHECK_DATE,
                "employee",
                ALLOWED_AUDITORIUMS,
                commands));

        verifyNoInteractions(employeeChecklistDao);
    }
}
