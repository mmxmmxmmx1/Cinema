package com.example.cinema.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.EmployeeChecklistDao;
import com.example.cinema.dao.EmployeeChecklistDao.ChecklistEntryRow;
import com.example.cinema.dao.EmployeeChecklistDao.ChecklistHistoryRow;

@Service
public class EmployeeChecklistService {

    public static final int MAX_BATCH_SIZE = 100;

    private static final int MAX_NOTE_LENGTH = 255;
    private static final int MAX_OPERATOR_LENGTH = 100;
    private static final List<ChecklistItemDefinition> SUPPORTED_ITEMS = List.of(
            new ChecklistItemDefinition("SCREEN", "螢幕與投影"),
            new ChecklistItemDefinition("AUDIO", "音響測試"),
            new ChecklistItemDefinition("SEAT", "座椅與走道"),
            new ChecklistItemDefinition("CLEAN", "清潔狀況"),
            new ChecklistItemDefinition("SAFETY", "消防與緊急設備"));

    private final EmployeeChecklistDao employeeChecklistDao;

    public EmployeeChecklistService(EmployeeChecklistDao employeeChecklistDao) {
        this.employeeChecklistDao = employeeChecklistDao;
    }

    public Map<String, ChecklistEntryData> loadEntriesByDate(LocalDate checkDate) {
        Map<String, ChecklistEntryData> map = new LinkedHashMap<>();
        for (ChecklistEntryRow row : employeeChecklistDao.findByDate(checkDate)) {
            map.put(key(row.auditorium(), row.itemCode()), new ChecklistEntryData(
                    row.auditorium(),
                    row.itemCode(),
                    row.itemLabel(),
                    row.checked(),
                    row.note() == null ? "" : row.note(),
                    row.updatedBy() == null ? "" : row.updatedBy(),
                    row.updatedAt() == null ? "" : row.updatedAt()));
        }
        return map;
    }

    public static List<ChecklistItemDefinition> supportedItems() {
        return SUPPORTED_ITEMS;
    }

    @Transactional
    public int saveChecklist(
            LocalDate checkDate,
            String operator,
            Set<String> allowedAuditoriums,
            List<ChecklistEntryCommand> commands) {
        if (commands == null || commands.isEmpty()) {
            return 0;
        }
        if (checkDate == null) {
            throw new IllegalArgumentException("檢查日期不可為空白。");
        }
        if (commands.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("單次最多只能儲存 " + MAX_BATCH_SIZE + " 個檢查項目。");
        }

        Set<String> normalizedAuditoriums = normalizeAuditoriums(allowedAuditoriums);
        String normalizedOperator = trimToLength(operator, MAX_OPERATOR_LENGTH);
        if (normalizedOperator.isEmpty()) {
            normalizedOperator = "unknown";
        }

        List<NormalizedChecklistEntry> normalizedEntries = new ArrayList<>(commands.size());
        Set<String> requestKeys = new HashSet<>();
        for (ChecklistEntryCommand command : commands) {
            if (command == null) {
                throw new IllegalArgumentException("檢查項目不可為空白。");
            }

            String auditorium = requireText(command.auditorium(), "影廳代碼");
            if (!normalizedAuditoriums.contains(auditorium)) {
                throw new IllegalArgumentException("未知的影廳代碼。");
            }

            String itemCode = requireText(command.itemCode(), "檢查項目代碼");
            String itemLabel = supportedItemLabel(itemCode);
            if (itemLabel == null) {
                throw new IllegalArgumentException("未知的檢查項目代碼。");
            }

            if (!requestKeys.add(key(auditorium, itemCode))) {
                throw new IllegalArgumentException("同一影廳不可重複提交相同檢查項目。");
            }

            normalizedEntries.add(new NormalizedChecklistEntry(
                    auditorium,
                    itemCode,
                    itemLabel,
                    command.checked(),
                    trimToLength(command.note(), MAX_NOTE_LENGTH)));
        }

        Instant updatedAt = AppClock.nowInstant();
        for (NormalizedChecklistEntry entry : normalizedEntries) {
            employeeChecklistDao.upsertChecklistEntry(
                    checkDate,
                    entry.auditorium(),
                    entry.itemCode(),
                    entry.itemLabel(),
                    entry.checked(),
                    entry.note(),
                    normalizedOperator,
                    updatedAt);
        }
        return normalizedEntries.size();
    }

    public List<ChecklistHistoryData> loadHistorySince(LocalDate startDate) {
        Map<String, HistoryAgg> aggMap = new LinkedHashMap<>();
        for (ChecklistHistoryRow row : employeeChecklistDao.findHistorySince(startDate)) {
            String aggKey = row.checkDate() + "|" + row.auditorium();
            HistoryAgg agg = aggMap.computeIfAbsent(aggKey, ignored -> new HistoryAgg(row.checkDate(), row.auditorium()));
            agg.total += 1;
            if (row.checked()) {
                agg.checked += 1;
            }

            Timestamp updatedAt = row.updatedAt();
            if (updatedAt != null && (agg.latestAt == null || updatedAt.after(agg.latestAt))) {
                agg.latestAt = updatedAt;
                agg.latestBy = row.updatedBy() == null ? "" : row.updatedBy();
            }
        }

        return aggMap.values().stream()
                .sorted(java.util.Comparator
                        .comparing((HistoryAgg h) -> h.date).reversed()
                        .thenComparing(h -> h.auditorium))
                .map(h -> {
                    int rate = h.total <= 0 ? 0 : (h.checked * 100 / h.total);
                    String latestAt = h.latestAt == null ? "" : h.latestAt.toLocalDateTime().toString().replace('T', ' ');
                    return new ChecklistHistoryData(
                            h.date.toString(),
                            h.auditorium,
                            h.checked,
                            h.total,
                            rate,
                            h.latestBy,
                            latestAt);
                })
                .toList();
    }

    private static String key(String auditorium, String itemCode) {
        return auditorium + "|" + itemCode;
    }

    private static Set<String> normalizeAuditoriums(Set<String> allowedAuditoriums) {
        if (allowedAuditoriums == null || allowedAuditoriums.isEmpty()) {
            throw new IllegalArgumentException("沒有可用的影廳代碼。");
        }
        Set<String> normalized = new HashSet<>();
        for (String auditorium : allowedAuditoriums) {
            if (!isBlank(auditorium)) {
                normalized.add(auditorium.trim());
            }
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("沒有可用的影廳代碼。");
        }
        return Set.copyOf(normalized);
    }

    private static String supportedItemLabel(String itemCode) {
        for (ChecklistItemDefinition item : SUPPORTED_ITEMS) {
            if (item.code().equals(itemCode)) {
                return item.label();
            }
        }
        return null;
    }

    private static String requireText(String value, String fieldName) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(fieldName + "不可為空白。");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String trimToLength(String value, int maxLength) {
        String safe = value == null ? "" : value.trim();
        if (safe.length() <= maxLength) {
            return safe;
        }
        return safe.substring(0, maxLength);
    }

    private static class HistoryAgg {
        private final LocalDate date;
        private final String auditorium;
        private int checked;
        private int total;
        private String latestBy = "";
        private Timestamp latestAt;

        private HistoryAgg(LocalDate date, String auditorium) {
            this.date = date;
            this.auditorium = auditorium;
        }
    }

    public record ChecklistEntryData(
            String auditorium,
            String itemCode,
            String itemLabel,
            boolean checked,
            String note,
            String updatedBy,
            String updatedAt) {
    }

    public record ChecklistEntryCommand(
            String auditorium,
            String itemCode,
            String itemLabel,
            boolean checked,
            String note) {
    }

    public record ChecklistItemDefinition(String code, String label) {
    }

    public record ChecklistHistoryData(
            String checkDate,
            String auditorium,
            int checked,
            int total,
            int completionRate,
            String latestBy,
            String latestAt) {
    }

    private record NormalizedChecklistEntry(
            String auditorium,
            String itemCode,
            String itemLabel,
            boolean checked,
            String note) {
    }
}
