package com.example.cinema.service;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.notification.provider", havingValue = "inapp", matchIfMissing = true)
public class InAppNotificationSender implements NotificationSender {

    private final JdbcTemplate jdbcTemplate;

    public InAppNotificationSender(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void send(NotificationCommand command) {
        if (command == null) {
            return;
        }
        String eventKey = nullableSafe(command.eventKey(), 160);
        try {
            jdbcTemplate.update(
                    "INSERT INTO notifications (event_key, member_id, category, title, message) " +
                            "VALUES (?, ?, ?, ?, ?)",
                    eventKey,
                    command.memberId(),
                    safe(command.category(), 30),
                    safe(command.title(), 150),
                    safe(command.message(), 500));
        } catch (DuplicateKeyException ex) {
            if (eventKey == null || !notificationExists(eventKey)) {
                throw ex;
            }
        }
    }

    private static String safe(String raw, int max) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    private static String nullableSafe(String raw, int max) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return safe(raw, max);
    }

    private boolean notificationExists(String eventKey) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE event_key = ?",
                Integer.class,
                eventKey);
        return count != null && count.intValue() > 0;
    }
}
