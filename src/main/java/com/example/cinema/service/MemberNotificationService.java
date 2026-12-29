package com.example.cinema.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.UserDao;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.dto.MemberNotificationResponse;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.User;

@Service
public class MemberNotificationService {

    private static final Logger log = LoggerFactory.getLogger(MemberNotificationService.class);

    private final JdbcTemplate jdbcTemplate;
    private final UserDao userDao;
    private final NotificationSender notificationSender;
    private final int retentionDays;

    public MemberNotificationService(
            JdbcTemplate jdbcTemplate,
            UserDao userDao,
            NotificationSender notificationSender,
            @Value("${app.notification.retention-days:30}") int retentionDays) {
        this.jdbcTemplate = jdbcTemplate;
        this.userDao = userDao;
        this.notificationSender = notificationSender;
        this.retentionDays = Math.max(1, retentionDays);
    }

    public void notifyOrderCreated(long memberId, long orderId, int totalPrice) {
        notifyOrderCreated(memberId, orderId, totalPrice, "ORDER_CREATED:" + orderId);
    }

    void notifyOrderCreated(long memberId, long orderId, int totalPrice, String eventKey) {
        notificationSender.send(new NotificationCommand(
                eventKey,
                memberId,
                "ORDER",
                "訂單已建立",
                "你的訂單 #" + orderId + " 已建立，待付款金額 $" + totalPrice + "。"));
    }

    public void notifyPaymentSuccess(long memberId, long orderId, String reference) {
        notifyPaymentSuccess(memberId, orderId, reference, "PAYMENT_SUCCEEDED:" + orderId);
    }

    void notifyPaymentSuccess(long memberId, long orderId, String reference, String eventKey) {
        notificationSender.send(new NotificationCommand(
                eventKey,
                memberId,
                "PAYMENT",
                "付款成功",
                "訂單 #" + orderId + " 付款成功，交易編號：" + nonEmpty(reference, "N/A") + "。"));
    }

    public void notifyPaymentFailed(long memberId, long orderId, String reason) {
        notifyPaymentFailed(memberId, orderId, reason, null);
    }

    void notifyPaymentFailed(long memberId, long orderId, String reason, String eventKey) {
        notificationSender.send(new NotificationCommand(
                eventKey,
                memberId,
                "PAYMENT",
                "付款失敗",
                "訂單 #" + orderId + " 付款失敗：" + nonEmpty(reason, "請稍後重試。")));
    }

    public void notifyOrderExpired(long memberId, long orderId, int timeoutMinutes) {
        notifyOrderExpired(memberId, orderId, timeoutMinutes, "ORDER_EXPIRED:" + orderId);
    }

    void notifyOrderExpired(long memberId, long orderId, int timeoutMinutes, String eventKey) {
        notificationSender.send(new NotificationCommand(
                eventKey,
                memberId,
                "ORDER",
                "訂單逾時",
                "訂單 #" + orderId + " 因超過 " + timeoutMinutes + " 分鐘未付款，已自動失效。"));
    }

    public void notifyOrderCancelled(long memberId, long orderId) {
        notifyOrderCancelled(memberId, orderId, "ORDER_CANCELLED:" + orderId);
    }

    void notifyOrderCancelled(long memberId, long orderId, String eventKey) {
        notificationSender.send(new NotificationCommand(
                eventKey,
                memberId,
                "ORDER",
                "訂單已取消",
                "訂單 #" + orderId + " 已取消。"));
    }

    public List<MemberNotificationResponse> listForMember(String memberUsername, int limit) {
        return listForMember(memberUsername, limit, null, null);
    }

    public List<MemberNotificationResponse> listForMember(
            String memberUsername,
            int limit,
            String category,
            Boolean unreadOnly) {
        User member = userDao.findMemberByUsername(memberUsername)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到會員帳號。"));

        int safeLimit = Math.max(1, Math.min(100, limit));
        Instant cutoff = notificationCutoff();
        String safeCategory = normalizeCategory(category);

        StringBuilder sql = new StringBuilder(
                "SELECT id, category, title, message, created_at, read_at FROM notifications " +
                        "WHERE member_id = ? AND created_at >= ?");
        List<Object> args = new ArrayList<>();
        args.add(member.getId());
        args.add(Timestamp.from(cutoff));

        if (safeCategory != null) {
            sql.append(" AND category = ?");
            args.add(safeCategory);
        }
        if (Boolean.TRUE.equals(unreadOnly)) {
            sql.append(" AND read_at IS NULL");
        } else if (Boolean.FALSE.equals(unreadOnly)) {
            sql.append(" AND read_at IS NOT NULL");
        }
        sql.append(" ORDER BY created_at DESC LIMIT ").append(safeLimit);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql.toString(), args.toArray());

        return rows.stream().map(this::toDto).toList();
    }

    public int markRead(String memberUsername, long notificationId) {
        User member = userDao.findMemberByUsername(memberUsername)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到會員帳號。"));
        Instant readAt = AppClock.nowInstant();

        return jdbcTemplate.update(
                "UPDATE notifications SET read_at = ? WHERE id = ? AND member_id = ? AND read_at IS NULL",
                Timestamp.from(readAt), notificationId, member.getId());
    }

    public int markAllRead(String memberUsername) {
        User member = userDao.findMemberByUsername(memberUsername)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到會員帳號。"));
        Instant readAt = AppClock.nowInstant();
        return jdbcTemplate.update(
                "UPDATE notifications SET read_at = ? WHERE member_id = ? AND read_at IS NULL",
                Timestamp.from(readAt), member.getId());
    }

    public int unreadCount(String memberUsername) {
        User member = userDao.findMemberByUsername(memberUsername)
                .orElseThrow(() -> new TicketPurchaseRuleViolationException("找不到會員帳號。"));
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE member_id = ? AND read_at IS NULL AND created_at >= ?",
                Integer.class,
                member.getId(),
                Timestamp.from(notificationCutoff()));
        return count == null ? 0 : Math.max(0, count.intValue());
    }

    @Scheduled(fixedDelayString = "${app.notification.cleanup-ms:3600000}")
    void scheduledNotificationCleanup() {
        try {
            purgeExpiredNotificationsAndCount();
        } catch (RuntimeException ex) {
            log.warn("Skip notification cleanup sweep: {}", safeMessage(ex));
        }
    }

    public void purgeExpiredNotifications() {
        purgeExpiredNotificationsAndCount();
    }

    public int purgeExpiredNotificationsAndCount() {
        Instant cutoff = notificationCutoff();
        try {
            return jdbcTemplate.update(
                    "DELETE FROM notifications WHERE created_at < ?",
                    Timestamp.from(cutoff));
        } catch (DataAccessException ex) {
            throw new ServiceUnavailableException("通知清理暫時無法執行。", ex);
        }
    }

    private static String safeMessage(RuntimeException ex) {
        if (ex == null || ex.getMessage() == null || ex.getMessage().isBlank()) {
            return "database unavailable";
        }
        String message = ex.getMessage().trim();
        return message.length() <= 300 ? message : message.substring(0, 300);
    }

    private MemberNotificationResponse toDto(Map<String, Object> row) {
        Instant readAt = toInstant(row.get("read_at"));
        return new MemberNotificationResponse(
                ((Number) row.get("id")).longValue(),
                String.valueOf(row.get("category")),
                String.valueOf(row.get("title")),
                String.valueOf(row.get("message")),
                readAt != null,
                toInstant(row.get("created_at")),
                readAt);
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toInstant();
        }
        if (value instanceof java.util.Date date) {
            return date.toInstant();
        }
        return null;
    }

    private static String nonEmpty(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value;
    }

    private Instant notificationCutoff() {
        return AppClock.nowInstant().minus(retentionDays, ChronoUnit.DAYS);
    }

    private String normalizeCategory(String category) {
        if (category == null) {
            return null;
        }
        String safe = category.trim().toUpperCase();
        if (safe.isEmpty()) {
            return null;
        }
        if ("ALL".equals(safe)) {
            return null;
        }
        if (!safe.matches("[A-Z_]+")) {
            return null;
        }
        return safe;
    }
}
