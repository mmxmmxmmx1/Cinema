package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.cinema.config.AppClock;
import com.example.cinema.dto.OrderDetailResponse;
import com.example.cinema.dto.OrderSummaryResponse;
import com.example.cinema.dto.UpcomingBookingResponse;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.exception.TicketPurchaseConflictException;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.SeatStatus;
import com.example.cinema.service.InAppNotificationSender;
import com.example.cinema.service.MemberLoyaltyService;
import com.example.cinema.service.MemberOrderService;
import com.example.cinema.service.MemberOrderQueryService;
import com.example.cinema.service.NotificationCommand;
import com.example.cinema.service.OrderMaintenanceService;
import com.example.cinema.service.OrderRepairSummary;
import com.example.cinema.service.OrderSideEffectOutboxProcessor;
import com.example.cinema.service.PaymentMode;
import com.example.cinema.service.PaymentGateway;
import com.example.cinema.service.OrderPaymentService;
import com.example.cinema.service.MovieService;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("會員訂單 E2E 流程整合測試")
class MemberOrderE2EIntegrationTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static final DateTimeFormatter SHOW_START_LABEL_FORMATTER = DateTimeFormatter.ofPattern("MM/dd HH:mm")
            .withZone(ZONE);
    private static final String MEMBER = "test123";
    private static final String MOVIE_ID = "mv-02";
    private static final String SHOWTIME_ID = "mv-02-st1";
    private static final String ACTIVE_WINDOW_BASE_SHOWTIME_ID = "mv-02-st4";
    private static final String LATER_OTHER_AUDITORIUM_SHOWTIME_ID = "mv-02-st5";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MemberOrderService memberOrderService;

    @Autowired
    private MemberOrderQueryService memberOrderQueryService;

    @Autowired
    private OrderMaintenanceService orderMaintenanceService;

    @Autowired
    private OrderPaymentService orderPaymentService;

    @Autowired
    private MovieService movieService;

    @Autowired
    private MemberLoyaltyService memberLoyaltyService;

    @Autowired
    private OrderSideEffectOutboxProcessor sideEffectOutboxProcessor;

    @MockitoSpyBean
    private PaymentGateway paymentGateway;

    @MockitoSpyBean
    private InAppNotificationSender notificationSender;

    @BeforeEach
    void setUpSchemaAndClock() throws Exception {
        setTestClock(ZonedDateTime.of(2026, 2, 12, 7, 10, 0, 0, ZONE).toInstant());

        jdbcTemplate.execute("DROP TABLE IF EXISTS movie_catalog");
        jdbcTemplate.execute("DROP TABLE IF EXISTS audit_logs");
        jdbcTemplate.execute("DROP TABLE IF EXISTS order_side_effect_outbox");
        jdbcTemplate.execute("DROP TABLE IF EXISTS notifications");
        jdbcTemplate.execute("DROP TABLE IF EXISTS payment_transactions");
        jdbcTemplate.execute("DROP TABLE IF EXISTS payment_idempotency");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_tickets");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_order_items");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_orders");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_screening_quota_slots");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_point_balance");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_point_ledger");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_point_redemptions");
        jdbcTemplate.execute("DROP TABLE IF EXISTS members");

        jdbcTemplate.execute(
                "CREATE TABLE members (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "nickname VARCHAR(100) NOT NULL UNIQUE, " +
                        "first_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "last_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "email VARCHAR(255), " +
                        "phone VARCHAR(50), " +
                        "password VARCHAR(255) NOT NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.execute(
                "CREATE TABLE member_orders (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "member_id BIGINT NOT NULL, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "show_date DATE NULL, " +
                        "show_start_at TIMESTAMP NULL, " +
                        "duration_minutes INT NOT NULL DEFAULT 0, " +
                        "auditorium VARCHAR(100) NOT NULL, " +
                        "total_qty INT NOT NULL, " +
                        "unit_price INT NOT NULL DEFAULT 300, " +
                        "total_price INT NOT NULL DEFAULT 0, " +
                        "status VARCHAR(20) NOT NULL, " +
                        "created_at TIMESTAMP NULL, " +
                        "paid_at TIMESTAMP NULL, " +
                        "cancelled_at TIMESTAMP NULL, " +
                        "failed_at TIMESTAMP NULL, " +
                        "expired_at TIMESTAMP NULL, " +
                        "failure_reason VARCHAR(255) NULL, " +
                        "payment_attempts INT NOT NULL DEFAULT 0, " +
                        "payment_reference VARCHAR(100) NULL, " +
                        "payment_mode VARCHAR(20) NULL, " +
                        "updated_at TIMESTAMP NULL)");

        jdbcTemplate.execute(
                "CREATE TABLE member_screening_quota_slots (" +
                        "member_id BIGINT NOT NULL, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "show_start_at TIMESTAMP NOT NULL, " +
                        "slot_no TINYINT NOT NULL, " +
                        "order_id BIGINT NOT NULL, " +
                        "PRIMARY KEY (member_id, movie_id, showtime_id, show_start_at, slot_no))");

        jdbcTemplate.execute(
                "CREATE TABLE member_order_items (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "order_id BIGINT NOT NULL, " +
                        "seat_id VARCHAR(10) NOT NULL)");

        jdbcTemplate.execute(
                "CREATE TABLE member_tickets (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "order_id BIGINT NULL, " +
                        "member_id BIGINT NOT NULL, " +
                        "movie_id VARCHAR(50) NOT NULL, " +
                        "showtime_id VARCHAR(50) NOT NULL, " +
                        "show_date DATE NOT NULL, " +
                        "show_start_at TIMESTAMP NOT NULL, " +
                        "auditorium VARCHAR(100) NOT NULL, " +
                        "seat_id VARCHAR(10) NOT NULL, " +
                        "purchased_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (movie_id, show_start_at, showtime_id, seat_id))");

        jdbcTemplate.execute(
                "CREATE TABLE payment_transactions (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "order_id BIGINT NOT NULL, " +
                        "member_id BIGINT NOT NULL, " +
                        "amount INT NOT NULL, " +
                        "mode VARCHAR(20) NOT NULL, " +
                        "gateway VARCHAR(50) NOT NULL, " +
                        "status VARCHAR(20) NOT NULL, " +
                        "reference VARCHAR(100), " +
                        "error_message VARCHAR(255), " +
                        "requested_at TIMESTAMP NULL, " +
                        "completed_at TIMESTAMP NULL)");

        jdbcTemplate.execute(
                "CREATE TABLE payment_idempotency (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "member_id BIGINT NOT NULL, " +
                        "order_id BIGINT NOT NULL, " +
                        "idempotency_key VARCHAR(120) NOT NULL, " +
                        "status VARCHAR(20) NOT NULL, " +
                        "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                        "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (member_id, order_id, idempotency_key))");

        jdbcTemplate.execute(
                "CREATE TABLE notifications (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "event_key VARCHAR(160) NULL UNIQUE, " +
                        "member_id BIGINT NOT NULL, " +
                        "category VARCHAR(30) NOT NULL, " +
                        "title VARCHAR(150) NOT NULL, " +
                        "message VARCHAR(500) NOT NULL, " +
                        "read_at TIMESTAMP NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

        createOrderSideEffectOutboxTable();

        jdbcTemplate.execute(
                "CREATE TABLE audit_logs (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "actor_type VARCHAR(30) NOT NULL, " +
                        "actor_id VARCHAR(100), " +
                        "action VARCHAR(50) NOT NULL, " +
                        "target_type VARCHAR(30), " +
                        "target_id VARCHAR(100), " +
                        "result VARCHAR(20) NOT NULL, " +
                        "detail VARCHAR(1000), " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.execute(
                "CREATE TABLE member_point_ledger (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "member_id BIGINT NOT NULL, " +
                        "event_key VARCHAR(100) NOT NULL, " +
                        "event_type VARCHAR(20) NOT NULL, " +
                        "ref_order_id BIGINT NULL, " +
                        "ref_redemption_id BIGINT NULL, " +
                        "amount INT NOT NULL DEFAULT 0, " +
                        "points_delta INT NOT NULL, " +
                        "description VARCHAR(255) NOT NULL, " +
                        "happened_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (event_key))");

        jdbcTemplate.execute(
                "CREATE TABLE member_point_balance (" +
                        "member_id BIGINT PRIMARY KEY, " +
                        "points_balance INT NOT NULL DEFAULT 0, " +
                        "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.execute(
                "CREATE TABLE member_point_redemptions (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "member_id BIGINT NOT NULL, " +
                        "reward_code VARCHAR(50) NOT NULL, " +
                        "reward_name VARCHAR(100) NOT NULL, " +
                        "points_spent INT NOT NULL, " +
                        "note VARCHAR(255), " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.update(
                "INSERT INTO members (nickname, password) VALUES (?, ?)",
                MEMBER,
                "{noop}test123");
    }

    @AfterEach
    void tearDownClock() throws Exception {
        resetClock();
    }

    @Test
    @DisplayName("訂票→付款→取消應釋放座位，且可再次購買同座位")
    void shouldPurchasePayCancelAndReleaseSeats() {
        List<String> seats = pickAvailableSeats(2);

        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        assertEquals("PENDING", created.status());

        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());
        assertEquals(2, countTicketsByOrder(created.orderId()));

        assertThrows(TicketPurchaseConflictException.class, () ->
                memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats));

        OrderDetailResponse cancelled = memberOrderService.cancelOrder(MEMBER, created.orderId());
        assertEquals("CANCELLED", cancelled.status());
        assertEquals(0, countTicketsByOrder(created.orderId()));

        OrderDetailResponse retry = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        OrderDetailResponse retryPaid = payOrder(MEMBER, retry.orderId(), "SUCCESS");
        assertEquals("PAID", retryPaid.status());
        assertEquals(2, countTicketsByOrder(retry.orderId()));
    }

    @Test
    @DisplayName("已停用電影不得建立新訂單")
    void shouldRejectCreatingOrderForDisabledMovie() {
        jdbcTemplate.execute(
                "CREATE TABLE movie_catalog (" +
                        "movie_id VARCHAR(50) PRIMARY KEY, " +
                        "enabled TINYINT NOT NULL)");
        jdbcTemplate.update(
                "INSERT INTO movie_catalog (movie_id, enabled) VALUES (?, 0)",
                MOVIE_ID);

        TicketPurchaseRuleViolationException error = assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, List.of("A01")));

        assertTrue(error.getMessage().contains("電影目前未上架"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member_orders", Integer.class));
    }

    @Test
    @DisplayName("同一 idempotency key 的重複付款請求不應重複扣款")
    void shouldHandlePaymentIdempotency() {
        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);

        OrderDetailResponse first = payOrder(MEMBER, created.orderId(), "SUCCESS", "idem-001");
        OrderDetailResponse second = payOrder(MEMBER, created.orderId(), "SUCCESS", "idem-001");

        assertEquals("PAID", first.status());
        assertEquals("PAID", second.status());
        assertEquals(1, countPaymentTransactions(created.orderId()));
    }

    @Test
    @DisplayName("呼叫付款閘道時不得持有資料庫交易")
    void shouldCallPaymentGatewayOutsideDatabaseTransaction() {
        boolean[] transactionActive = { true };
        doAnswer(invocation -> {
            transactionActive[0] = TransactionSynchronizationManager.isActualTransactionActive();
            return invocation.callRealMethod();
        }).when(paymentGateway).charge(any());

        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS", "tx-boundary-001");

        assertEquals("PAID", paid.status());
        assertFalse(transactionActive[0], "付款閘道呼叫期間不可持有 Spring 資料庫交易");
        verify(paymentGateway, times(1)).charge(any());
    }

    @Test
    @DisplayName("付款成功通知失敗時，PAID 狀態不得回滾且 outbox 可冪等重試")
    void shouldKeepPaidStateAndRetrySideEffectsWhenNotificationFails() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        doThrow(new IllegalStateException("notification unavailable"))
                .when(notificationSender).send(any());

        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS", "outbox-pay-001");

        assertEquals("PAID", paid.status());
        assertEquals("SUCCESS", paymentTransactionStatus(created.orderId()));
        assertEquals(0, pointBalanceOfMember(MEMBER), "通知失敗時點數交易也應回滾並等待重試");
        assertEquals(0, countNotifications("PAYMENT_SUCCEEDED:" + created.orderId()));
        long outboxId = pendingOutboxId("PAYMENT_SUCCEEDED:" + created.orderId());
        assertTrue(outboxAttemptCount(outboxId) >= 1);

        doCallRealMethod().when(notificationSender).send(any());
        assertTrue(sideEffectOutboxProcessor.processNow(outboxId));
        assertFalse(sideEffectOutboxProcessor.processNow(outboxId), "已完成事件不得重複執行");

        assertEquals(30, pointBalanceOfMember(MEMBER));
        assertEquals(1, countPointLedgerEvents("ORDER_PAID:" + created.orderId()));
        assertEquals(1, countNotifications("PAYMENT_SUCCEEDED:" + created.orderId()));
        assertEquals(1, countProcessedOutboxEvents("PAYMENT_SUCCEEDED:" + created.orderId()));
    }

    @Test
    @DisplayName("點數帳本故障時，付款成功事件不得被誤標完成")
    void shouldKeepPaymentSideEffectPendingWhenPointLedgerIsUnavailable() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        jdbcTemplate.execute("DROP TABLE member_point_ledger");

        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS", "outbox-points-001");

        assertEquals("PAID", paid.status());
        assertEquals("SUCCESS", paymentTransactionStatus(created.orderId()));
        assertEquals(0, pointBalanceOfMember(MEMBER));
        assertEquals(0, countNotifications("PAYMENT_SUCCEEDED:" + created.orderId()));
        long outboxId = pendingOutboxId("PAYMENT_SUCCEEDED:" + created.orderId());
        assertTrue(outboxAttemptCount(outboxId) >= 1);
    }

    @Test
    @DisplayName("付款完成後明細查詢失敗不得把已成功付款改記為 UNKNOWN")
    void shouldNotMarkSuccessfulPaymentUnknownWhenResponseQueryFails() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            jdbcTemplate.execute("DROP TABLE member_order_items");
            return result;
        }).when(paymentGateway).charge(any());

        ServiceUnavailableException error = assertThrows(
                ServiceUnavailableException.class,
                () -> payOrder(MEMBER, created.orderId(), "SUCCESS", "response-query-001"));

        assertTrue(error.getMessage().contains("付款結果已寫入"));
        assertEquals("PAID", orderStatus(created.orderId()));
        assertEquals("SUCCESS", paymentTransactionStatus(created.orderId()));
        assertEquals(
                "SUCCEEDED",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM payment_idempotency WHERE order_id = ? AND idempotency_key = ?",
                        String.class,
                        created.orderId(),
                        "response-query-001"));
    }

    @Test
    @DisplayName("取消通知失敗時，取消狀態不得回滾且點數回沖可重試")
    void shouldKeepCancelledStateAndRetryPointRollbackWhenNotificationFails() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals(30, pointBalanceOfMember(MEMBER));
        doThrow(new IllegalStateException("notification unavailable"))
                .when(notificationSender).send(any());

        OrderDetailResponse cancelled = memberOrderService.cancelOrder(MEMBER, created.orderId());

        assertEquals("CANCELLED", cancelled.status());
        assertEquals("CANCELLED", orderStatus(created.orderId()));
        assertEquals(0, countTicketsByOrder(created.orderId()));
        assertEquals(30, pointBalanceOfMember(MEMBER), "失敗的副作用交易不得只回沖一半");
        long outboxId = pendingOutboxId("ORDER_CANCELLED:" + created.orderId());

        doCallRealMethod().when(notificationSender).send(any());
        assertTrue(sideEffectOutboxProcessor.processNow(outboxId));
        assertEquals(0, pointBalanceOfMember(MEMBER));
        assertEquals(1, countPointLedgerEvents("ORDER_CANCELLED:" + created.orderId()));
        assertEquals(1, countNotifications("ORDER_CANCELLED:" + created.orderId()));
    }

    @Test
    @DisplayName("付款副作用晚於取消執行時，重試不得把點數加回已取消訂單")
    void shouldKeepZeroPointsWhenDelayedPaymentSideEffectRunsAfterCancellation() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        doAnswer(invocation -> {
            NotificationCommand command = invocation.getArgument(0);
            if (command.eventKey() != null && command.eventKey().startsWith("PAYMENT_SUCCEEDED:")) {
                throw new IllegalStateException("payment notification unavailable");
            }
            return invocation.callRealMethod();
        }).when(notificationSender).send(any());

        payOrder(MEMBER, created.orderId(), "SUCCESS");
        long paymentOutboxId = pendingOutboxId("PAYMENT_SUCCEEDED:" + created.orderId());
        assertEquals(0, pointBalanceOfMember(MEMBER));

        doCallRealMethod().when(notificationSender).send(any());
        memberOrderService.cancelOrder(MEMBER, created.orderId());
        assertEquals("CANCELLED", orderStatus(created.orderId()));
        assertEquals(0, pointBalanceOfMember(MEMBER));

        assertTrue(sideEffectOutboxProcessor.processNow(paymentOutboxId));
        assertEquals(0, pointBalanceOfMember(MEMBER));
        assertEquals(1, countPointLedgerEvents("ORDER_PAID:" + created.orderId()));
        assertEquals(1, countPointLedgerEvents("ORDER_CANCELLED:" + created.orderId()));
        assertEquals(1, countNotifications("PAYMENT_SUCCEEDED:" + created.orderId()));
        assertEquals(1, countNotifications("ORDER_CANCELLED:" + created.orderId()));
    }

    @Test
    @DisplayName("付款閘道例外應記為 UNKNOWN 並阻擋重複扣款")
    void shouldFailClosedWhenGatewayResultIsUnknown() {
        doThrow(new IllegalStateException("gateway disconnected"))
                .when(paymentGateway).charge(any());

        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));

        TicketPurchaseRuleViolationException first = assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> payOrder(MEMBER, created.orderId(), "SUCCESS", "unknown-001"));
        assertTrue(first.getMessage().contains("避免重複扣款"));
        assertEquals("PENDING", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        assertEquals(
                "UNKNOWN",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM payment_transactions WHERE order_id = ?",
                        String.class,
                        created.orderId()));
        assertEquals(
                "UNKNOWN",
                jdbcTemplate.queryForObject(
                        "SELECT status FROM payment_idempotency WHERE order_id = ? AND idempotency_key = ?",
                        String.class,
                        created.orderId(),
                        "unknown-001"));

        jdbcTemplate.update(
                "UPDATE member_orders SET created_at = ? WHERE id = ?",
                Timestamp.from(AppClock.nowInstant().minus(30, java.time.temporal.ChronoUnit.MINUTES)),
                created.orderId());
        orderMaintenanceService.expireTimedOutPendingOrders();
        assertEquals("PENDING", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        assertEquals(1, countTicketsByOrder(created.orderId()));

        TicketPurchaseRuleViolationException retry = assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> payOrder(MEMBER, created.orderId(), "SUCCESS", "unknown-001"));
        assertTrue(retry.getMessage().contains("避免重複扣款"));
        TicketPurchaseRuleViolationException cancellation = assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.cancelOrder(MEMBER, created.orderId()));
        assertTrue(cancellation.getMessage().contains("避免重複扣款"));
        verify(paymentGateway, times(1)).charge(any());
    }

    @Test
    @DisplayName("逾期排程不得釋放正在付款中的訂單")
    void shouldNotExpireOrderWhilePaymentIsProcessing() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?",
                Long.class,
                MEMBER);
        jdbcTemplate.update(
                "INSERT INTO payment_transactions " +
                        "(order_id, member_id, amount, mode, gateway, status, requested_at) " +
                        "VALUES (?, ?, 300, 'SUCCESS', 'MOCK', 'PROCESSING', ?)",
                created.orderId(),
                memberId,
                Timestamp.from(AppClock.nowInstant()));
        jdbcTemplate.update(
                "UPDATE member_orders SET created_at = ? WHERE id = ?",
                Timestamp.from(AppClock.nowInstant().minus(30, java.time.temporal.ChronoUnit.MINUTES)),
                created.orderId());

        orderMaintenanceService.expireTimedOutPendingOrders();

        assertEquals("PENDING", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        assertEquals("PROCESSING", paymentTransactionStatus(created.orderId()));
        assertEquals(1, countTicketsByOrder(created.orderId()));
    }

    @Test
    @DisplayName("逾時付款重試遭拒後仍須提交 UNKNOWN，座位不得顯示可選")
    void shouldCommitUnknownBeforeRejectingRetryAndKeepSeatReserved() {
        String seat = pickAvailableSeats(1).get(0);
        OrderDetailResponse order = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, List.of(seat));
        Timestamp staleAt = Timestamp.from(AppClock.nowInstant().minusSeconds(1800));
        jdbcTemplate.update(
                "INSERT INTO payment_transactions (order_id, member_id, amount, mode, gateway, status, requested_at) " +
                        "SELECT id, member_id, total_price, 'SUCCESS', 'MOCK', 'PROCESSING', ? " +
                        "FROM member_orders WHERE id = ?",
                staleAt, order.orderId());
        jdbcTemplate.update("UPDATE member_orders SET created_at = ? WHERE id = ?", staleAt, order.orderId());
        assertTrue(isSeatReserved(seat));

        TicketPurchaseRuleViolationException retry = assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> payOrder(MEMBER, order.orderId(), "SUCCESS", "stale-retry"));
        assertTrue(retry.getMessage().contains("避免重複扣款"));
        assertEquals("UNKNOWN", paymentTransactionStatus(order.orderId()));
        TicketPurchaseRuleViolationException cancel = assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.cancelOrder(MEMBER, order.orderId()));
        assertTrue(cancel.getMessage().contains("避免重複扣款"));
        orderMaintenanceService.expireTimedOutPendingOrders();

        assertEquals("PENDING", orderStatus(order.orderId()));
        assertTrue(isSeatReserved(seat));
        assertEquals(1, countPaymentTransactions(order.orderId()));
        verify(paymentGateway, times(0)).charge(any());
    }

    @Test
    @DisplayName("排程轉 UNKNOWN 後，原付款的確定結果仍可寫回同一筆交易")
    void shouldAcceptOriginalPaymentResultAfterStaleRecovery() {
        OrderDetailResponse order = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        doAnswer(invocation -> {
            jdbcTemplate.update("UPDATE payment_transactions SET requested_at = ? WHERE order_id = ?",
                    Timestamp.from(AppClock.nowInstant().minusSeconds(180)), order.orderId());
            orderPaymentService.recoverStalePaymentAttempts();
            assertEquals("UNKNOWN", paymentTransactionStatus(order.orderId()));
            return invocation.callRealMethod();
        }).when(paymentGateway).charge(any());

        assertEquals("PAID", payOrder(MEMBER, order.orderId(), "SUCCESS", "late-original").status());
        assertEquals("SUCCESS", paymentTransactionStatus(order.orderId()));
        assertEquals(1, countPaymentTransactions(order.orderId()));
        assertEquals(1, countTicketsByOrder(order.orderId()));
    }

    private boolean isSeatReserved(String seatId) {
        return movieService.getSeatLayout(MOVIE_ID, SHOWTIME_ID).getSeats().stream()
                .anyMatch(seat -> seatId.equals(seat.getSeatId()) && seat.isReserved());
    }

    @Test
    @DisplayName("一筆逾期通知失敗不得回滾整批訂單，待修復後可逐筆重試")
    void shouldExpireWholeBatchWhenNotificationsFailAndRetryLater() {
        List<String> seats = pickAvailableSeats(2);
        OrderDetailResponse first = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, List.of(seats.get(0)));
        OrderDetailResponse second = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, List.of(seats.get(1)));
        Timestamp timedOutAt = Timestamp.from(AppClock.nowInstant().minus(30, java.time.temporal.ChronoUnit.MINUTES));
        jdbcTemplate.update(
                "UPDATE member_orders SET created_at = ? WHERE id IN (?, ?)",
                timedOutAt,
                first.orderId(),
                second.orderId());
        doThrow(new IllegalStateException("notification unavailable"))
                .when(notificationSender).send(any());

        orderMaintenanceService.expireTimedOutPendingOrders();

        assertEquals("EXPIRED", orderStatus(first.orderId()));
        assertEquals("EXPIRED", orderStatus(second.orderId()));
        assertEquals(0, countTicketsByOrder(first.orderId()));
        assertEquals(0, countTicketsByOrder(second.orderId()));
        List<Long> pendingIds = jdbcTemplate.queryForList(
                "SELECT id FROM order_side_effect_outbox " +
                        "WHERE event_type = 'ORDER_EXPIRED' AND processed_at IS NULL ORDER BY id",
                Long.class);
        assertEquals(2, pendingIds.size());

        doCallRealMethod().when(notificationSender).send(any());
        pendingIds.forEach(id -> assertTrue(sideEffectOutboxProcessor.processNow(id)));
        assertEquals(1, countNotifications("ORDER_EXPIRED:" + first.orderId()));
        assertEquals(1, countNotifications("ORDER_EXPIRED:" + second.orderId()));
    }

    @Test
    @DisplayName("付款失敗後仍保留鎖位，且可在逾時前重新付款成功")
    void shouldAllowRetryPaymentAfterFailure() {
        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);

        OrderDetailResponse failed = payOrder(MEMBER, created.orderId(), "FAILED");
        assertEquals("FAILED", failed.status());
        assertEquals(1, countTicketsByOrder(created.orderId()));

        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());
        assertEquals(1, countTicketsByOrder(created.orderId()));
    }

    @Test
    @DisplayName("付款失敗訂單逾時後也應失效並釋放鎖位")
    void shouldExpireFailedOrderAndReleaseSeats() throws Exception {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        OrderDetailResponse failed = payOrder(MEMBER, created.orderId(), "FAILED");
        assertEquals("FAILED", failed.status());

        jdbcTemplate.update(
                "UPDATE member_orders SET created_at = ? WHERE id = ?",
                Timestamp.from(ZonedDateTime.of(2026, 2, 12, 7, 0, 0, 0, ZONE).toInstant()),
                created.orderId());
        setTestClock(ZonedDateTime.of(2026, 2, 12, 7, 30, 0, 0, ZONE).toInstant());

        orderMaintenanceService.expireTimedOutPendingOrders();

        assertEquals("EXPIRED", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        assertEquals(0, countTicketsByOrder(created.orderId()));
    }

    @Test
    @DisplayName("逾期排程每次只處理最舊的 100 筆訂單")
    void shouldExpireTimedOutOrdersInOldestFirstBatches() {
        Long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?",
                Long.class,
                MEMBER);
        Instant oldestCreatedAt = ZonedDateTime.of(2026, 2, 12, 5, 0, 0, 0, ZONE).toInstant();
        for (int index = 0; index < 101; index++) {
            jdbcTemplate.update(
                    "INSERT INTO member_orders " +
                            "(id, member_id, movie_id, showtime_id, auditorium, total_qty, unit_price, " +
                            "total_price, status, created_at) VALUES (?, ?, ?, ?, ?, 1, 300, 300, ?, ?)",
                    1_000L + index,
                    memberId,
                    MOVIE_ID,
                    SHOWTIME_ID,
                    "1號廳",
                    index % 2 == 0 ? "PENDING" : "FAILED",
                    Timestamp.from(oldestCreatedAt.plusSeconds(index)));
        }

        orderMaintenanceService.expireTimedOutPendingOrders();

        assertEquals(100, countOrdersWithStatus("EXPIRED"));
        assertEquals("EXPIRED", orderStatus(1_000L));
        assertEquals("PENDING", orderStatus(1_100L));

        orderMaintenanceService.expireTimedOutPendingOrders();

        assertEquals(101, countOrdersWithStatus("EXPIRED"));
        assertEquals("EXPIRED", orderStatus(1_100L));
    }

    @Test
    @DisplayName("狀態修復不得刪除尚未逾時訂單的有效鎖位")
    void shouldPreserveFreshPendingSeatHoldDuringRepair() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));

        OrderRepairSummary summary = orderMaintenanceService.repairOrderStatuses();

        assertEquals("PENDING", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        assertEquals(1, countTicketsByOrder(created.orderId()));
        assertEquals(0, summary.releasedTickets());
    }

    @Test
    @DisplayName("付款時間已寫入但狀態未更新時，修復應還原鎖位、點數與 PAID 狀態")
    void shouldRepairPaidOrderWithItsSideEffects() {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        jdbcTemplate.update(
                "UPDATE member_orders SET paid_at = ? WHERE id = ?",
                Timestamp.from(AppClock.nowInstant()),
                created.orderId());
        jdbcTemplate.update("DELETE FROM member_tickets WHERE order_id = ?", created.orderId());

        OrderRepairSummary summary = orderMaintenanceService.repairOrderStatuses();

        assertEquals(1, summary.pendingToPaid());
        assertEquals("PAID", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        assertEquals(1, countTicketsByOrder(created.orderId()));
        assertEquals(30, pointBalanceOfMember(MEMBER));
    }

    @Test
    @DisplayName("同一訂單併發付款只能呼叫一次付款流程")
    void shouldProcessOnlyOneConcurrentPaymentForSameOrder() throws Exception {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = executor.submit(payConcurrently(MEMBER, created.orderId(), startLatch));
            Future<String> second = executor.submit(payConcurrently(MEMBER, created.orderId(), startLatch));
            startLatch.countDown();

            List<String> results = List.of(
                    first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter("PAID"::equals).count());
            assertEquals(1, results.stream().filter("REJECTED"::equals).count());
            assertEquals(1, countPaymentTransactions(created.orderId()));
            assertEquals("PAID", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("付款與取消併發時不得在取消後重新變成 PAID")
    void shouldKeepOrderCancelledWhenPaymentAndCancellationRace() throws Exception {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> payment = executor.submit(payConcurrently(MEMBER, created.orderId(), startLatch));
            Future<String> cancellation = executor.submit(() -> {
                startLatch.await(5, TimeUnit.SECONDS);
                try {
                    return memberOrderService.cancelOrder(MEMBER, created.orderId()).status();
                } catch (TicketPurchaseRuleViolationException ex) {
                    return "REJECTED";
                }
            });
            startLatch.countDown();
            String paymentResult = payment.get(10, TimeUnit.SECONDS);
            String cancellationResult = cancellation.get(10, TimeUnit.SECONDS);

            String finalStatus = memberOrderQueryService.getOrder(MEMBER, created.orderId()).status();
            if ("CANCELLED".equals(cancellationResult)) {
                assertTrue(
                        "REJECTED".equals(paymentResult) || "PAID".equals(paymentResult),
                        "取消先完成時付款應被拒絕；付款先完成時則允許緊接著取消");
                assertEquals("CANCELLED", finalStatus);
                assertEquals(0, countTicketsByOrder(created.orderId()));
                assertEquals("PAID".equals(paymentResult) ? 1 : 0, countPaymentTransactions(created.orderId()));
            } else {
                assertEquals("REJECTED", cancellationResult);
                assertEquals("PAID", paymentResult);
                assertEquals("PAID", finalStatus);
                assertEquals(1, countTicketsByOrder(created.orderId()));
                assertEquals(1, countPaymentTransactions(created.orderId()));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("付款閘道處理中時取消必須被拒絕")
    void shouldRejectCancellationWhilePaymentGatewayIsProcessing() throws Exception {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        CountDownLatch gatewayStarted = new CountDownLatch(1);
        CountDownLatch releaseGateway = new CountDownLatch(1);
        doAnswer(invocation -> {
            gatewayStarted.countDown();
            if (!releaseGateway.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("payment gateway test timed out");
            }
            return invocation.callRealMethod();
        }).when(paymentGateway).charge(any());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<OrderDetailResponse> payment = executor.submit(
                    () -> payOrder(MEMBER, created.orderId(), "SUCCESS", "processing-cancel-001"));
            assertTrue(gatewayStarted.await(5, TimeUnit.SECONDS), "付款請求未進入閘道處理階段");

            TicketPurchaseRuleViolationException cancellation = assertThrows(
                    TicketPurchaseRuleViolationException.class,
                    () -> memberOrderService.cancelOrder(MEMBER, created.orderId()));
            assertTrue(cancellation.getMessage().contains("付款請求處理中"));

            releaseGateway.countDown();
            assertEquals("PAID", payment.get(10, TimeUnit.SECONDS).status());
            assertEquals("PAID", memberOrderQueryService.getOrder(MEMBER, created.orderId()).status());
            assertEquals(1, countPaymentTransactions(created.orderId()));
            assertEquals(1, countTicketsByOrder(created.orderId()));
        } finally {
            releaseGateway.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("同一會員併發建立兩筆訂單仍不得超過同場次四張")
    void shouldEnforcePerScreeningCapAcrossConcurrentOrders() throws Exception {
        List<String> seats = pickAvailableSeats(6);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Callable<String> first = createConcurrently(seats.subList(0, 3), startLatch);
            Callable<String> second = createConcurrently(seats.subList(3, 6), startLatch);
            Future<String> firstResult = executor.submit(first);
            Future<String> secondResult = executor.submit(second);
            startLatch.countDown();

            List<String> results = List.of(
                    firstResult.get(10, TimeUnit.SECONDS),
                    secondResult.get(10, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter("PENDING"::equals).count());
            assertEquals(1, results.stream().filter("REJECTED"::equals).count());
            assertEquals(3, countMemberTicketsForShowtime(MEMBER, SHOWTIME_ID));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("取消歷史訂單後仍應保留建立時的場次日期時間")
    void shouldKeepCancelledOrderShowtimeSnapshot() throws Exception {
        OrderDetailResponse created = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(1));
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        memberOrderService.cancelOrder(MEMBER, created.orderId());

        setTestClock(ZonedDateTime.of(2026, 2, 20, 7, 10, 0, 0, ZONE).toInstant());
        OrderDetailResponse historical = memberOrderQueryService.getOrder(MEMBER, created.orderId());

        assertEquals("CANCELLED", historical.status());
        assertEquals(paid.showStartAt(), historical.showStartAt());
    }

    @Test
    @DisplayName("取消已付款訂單時應回滾紅利點數")
    void shouldRollbackPointsAfterPaidOrderCancelled() {
        List<String> seats = pickAvailableSeats(2);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());
        assertEquals(60, pointBalanceOfMember(MEMBER));

        OrderDetailResponse cancelled = memberOrderService.cancelOrder(MEMBER, created.orderId());
        assertEquals("CANCELLED", cancelled.status());
        assertEquals(0, pointBalanceOfMember(MEMBER));
    }

    @Test
    @DisplayName("兌換後取消原訂單應保留點數負債，重算不得歸零")
    void shouldPreservePointDebtAfterRedeemingAndCancellingPaidOrder() {
        OrderDetailResponse firstOrder = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(2));
        payOrder(MEMBER, firstOrder.orderId(), "SUCCESS");
        assertEquals(60, memberLoyaltyService.currentPoints(MEMBER));

        assertEquals(10, memberLoyaltyService.redeem(MEMBER, "POPCORN_S"));
        memberOrderService.cancelOrder(MEMBER, firstOrder.orderId());

        assertEquals(-50, pointBalanceOfMember(MEMBER));
        assertEquals(-50, memberLoyaltyService.currentPoints(MEMBER));
        assertEquals(-50, pointLedgerSumOfMember(MEMBER));
        assertThrows(
                TicketPurchaseRuleViolationException.class,
                () -> memberLoyaltyService.redeem(MEMBER, "POPCORN_S"));

        assertEquals(1, memberLoyaltyService.recalculateAllMemberPointBalances());
        assertEquals(-50, pointBalanceOfMember(MEMBER));
        assertEquals(-50, memberLoyaltyService.currentPoints(MEMBER));

        OrderDetailResponse secondOrder = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, SHOWTIME_ID, pickAvailableSeats(2));
        payOrder(MEMBER, secondOrder.orderId(), "SUCCESS");
        assertEquals(10, memberLoyaltyService.currentPoints(MEMBER));
    }

    @Test
    @DisplayName("開演前 30 分鐘內不可取消已付款訂單")
    void shouldRejectCancelWithinThirtyMinutesBeforeShowtime() throws Exception {
        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());

        setTestClock(ZonedDateTime.of(2026, 2, 12, 8, 30, 0, 0, ZONE).toInstant());
        assertThrows(TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.cancelOrder(MEMBER, created.orderId()));
    }

    @Test
    @DisplayName("開演後不可取消已付款訂單")
    void shouldRejectCancelAfterShowStarted() throws Exception {
        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());

        setTestClock(ZonedDateTime.of(2026, 2, 12, 9, 10, 0, 0, ZONE).toInstant());
        assertThrows(TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.cancelOrder(MEMBER, created.orderId()));
    }

    @Test
    @DisplayName("我的訂單與即將欣賞場次的日期/時間顯示應一致")
    void shouldKeepShowStartDateTimeConsistentAcrossViews() {
        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());

        OrderSummaryResponse activeOrder = memberOrderQueryService.listActiveOrders(MEMBER, 10).stream()
                .filter(o -> o.orderId() == created.orderId())
                .findFirst()
                .orElseThrow();
        UpcomingBookingResponse upcomingBooking = memberOrderQueryService.listUpcomingBookings(MEMBER, 10).stream()
                .filter(o -> o.orderId() == created.orderId())
                .findFirst()
                .orElseThrow();

        assertNotNull(activeOrder.showStartAt());
        assertNotNull(upcomingBooking.showStartAt());
        assertEquals(activeOrder.showStartAt(), upcomingBooking.showStartAt());
        assertEquals(SHOW_START_LABEL_FORMATTER.format(activeOrder.showStartAt()), upcomingBooking.showStartLabel());
    }

    @Test
    @DisplayName("即使已有 200 筆歷史訂單，即將到來查詢仍應先篩選未開演場次再套用筆數限制")
    void shouldFilterUpcomingBookingsBeforeApplyingLimit() {
        Instant now = ZonedDateTime.of(2026, 2, 12, 7, 10, 0, 0, ZONE).toInstant();
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?",
                Long.class,
                MEMBER);

        for (int index = 0; index < 200; index++) {
            Instant historicalStart = now.minusSeconds((long) (index + 1) * 3600L);
            insertPaidTicket(1_000L + index, memberId, historicalStart);
        }
        long futureOrderId = 9_000L;
        Instant futureStart = now.plusSeconds(3600L);
        insertPaidTicket(futureOrderId, memberId, futureStart);

        List<UpcomingBookingResponse> upcoming = memberOrderQueryService.listUpcomingBookings(MEMBER, 1);

        assertEquals(1, upcoming.size());
        assertEquals(futureOrderId, upcoming.get(0).orderId());
        assertEquals(futureStart, upcoming.get(0).showStartAt());
    }

    @Test
    @DisplayName("單筆訂單超過 4 張應被拒絕")
    void shouldRejectMoreThanFourTicketsPerOrder() {
        List<String> seats = pickAvailableSeats(5);
        assertThrows(TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats));
    }

    @Test
    @DisplayName("待付款訂單應先鎖位，逾時後自動失效並釋放座位")
    void shouldExpirePendingOrderAndReleaseSeats() throws Exception {
        String rival = "lockrival";
        jdbcTemplate.update(
                "INSERT INTO members (nickname, password) VALUES (?, ?)",
                rival,
                "{noop}test123");

        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        assertThrows(TicketPurchaseConflictException.class,
                () -> memberOrderService.createOrder(rival, MOVIE_ID, SHOWTIME_ID, seats));

        jdbcTemplate.update(
                "UPDATE member_orders SET created_at = ? WHERE id = ?",
                Timestamp.from(ZonedDateTime.of(2026, 2, 12, 7, 10, 0, 0, ZONE).toInstant()),
                created.orderId());

        setTestClock(ZonedDateTime.of(2026, 2, 12, 7, 30, 0, 0, ZONE).toInstant());
        orderMaintenanceService.expireTimedOutPendingOrders();

        OrderDetailResponse expired = memberOrderQueryService.getOrder(MEMBER, created.orderId());
        assertEquals("EXPIRED", expired.status());
        assertEquals(0, countTicketsByOrder(created.orderId()));

        OrderDetailResponse retry = memberOrderService.createOrder(rival, MOVIE_ID, SHOWTIME_ID, seats);
        assertEquals("PENDING", retry.status());
    }

    @Test
    @DisplayName("會員可在同一天購買不同影廳場次")
    void shouldAllowCrossAuditoriumPurchaseOnSameDay() throws Exception {
        List<String> firstShowSeats = pickAvailableSeats(SHOWTIME_ID, 4);
        OrderDetailResponse firstOrder = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, firstShowSeats);
        OrderDetailResponse firstPaid = payOrder(MEMBER, firstOrder.orderId(), "SUCCESS");
        assertEquals("PAID", firstPaid.status());

        List<String> otherAuditoriumSeats = pickAvailableSeats(LATER_OTHER_AUDITORIUM_SHOWTIME_ID, 1);
        OrderDetailResponse secondOrder = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, LATER_OTHER_AUDITORIUM_SHOWTIME_ID, otherAuditoriumSeats);
        assertEquals("PENDING", secondOrder.status());
        OrderDetailResponse secondPaid = payOrder(MEMBER, secondOrder.orderId(), "SUCCESS");
        assertEquals("PAID", secondPaid.status());
    }

    @Test
    @DisplayName("同會員同一場次最多 4 張，且跨日不互相影響")
    void shouldEnforcePerScreeningCapPerMemberWithoutCrossDayInterference() throws Exception {
        setTestClock(ZonedDateTime.of(2026, 2, 12, 16, 0, 0, 0, ZONE).toInstant());
        List<String> historicalSeats = pickAvailableSeats(ACTIVE_WINDOW_BASE_SHOWTIME_ID, 4);
        OrderDetailResponse historicalOrder = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, ACTIVE_WINDOW_BASE_SHOWTIME_ID, historicalSeats);
        OrderDetailResponse historicalPaid = payOrder(MEMBER, historicalOrder.orderId(), "SUCCESS");
        assertEquals("PAID", historicalPaid.status());

        List<String> historicalExtraSeat = pickAvailableSeats(ACTIVE_WINDOW_BASE_SHOWTIME_ID, 1);
        assertThrows(TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.createOrder(
                        MEMBER, MOVIE_ID, ACTIVE_WINDOW_BASE_SHOWTIME_ID, historicalExtraSeat));

        setTestClock(ZonedDateTime.of(2026, 2, 25, 16, 0, 0, 0, ZONE).toInstant());
        List<String> todaySeats = pickAvailableSeats(ACTIVE_WINDOW_BASE_SHOWTIME_ID, 4);
        OrderDetailResponse todayOrder = memberOrderService.createOrder(
                MEMBER, MOVIE_ID, ACTIVE_WINDOW_BASE_SHOWTIME_ID, todaySeats);
        OrderDetailResponse todayPaid = payOrder(MEMBER, todayOrder.orderId(), "SUCCESS");
        assertEquals("PAID", todayPaid.status());

        List<String> todayExtraSeat = pickAvailableSeats(ACTIVE_WINDOW_BASE_SHOWTIME_ID, 1);
        assertThrows(TicketPurchaseRuleViolationException.class,
                () -> memberOrderService.createOrder(
                        MEMBER, MOVIE_ID, ACTIVE_WINDOW_BASE_SHOWTIME_ID, todayExtraSeat));
    }

    @Test
    @DisplayName("每個影廳都應套用同場次每會員 4 張上限")
    void shouldApplyPerScreeningCapAcrossAllAuditoriums() {
        Map<String, String> showtimeByAuditorium = Map.of(
                "1號廳", "mv-02-st1",
                "2號廳", "mv-02-st2",
                "3號廳", "mv-02-st3");

        for (Map.Entry<String, String> entry : showtimeByAuditorium.entrySet()) {
            String auditorium = entry.getKey();
            String showtimeId = entry.getValue();

            List<String> seats = pickAvailableSeats(showtimeId, 4);
            OrderDetailResponse order = memberOrderService.createOrder(MEMBER, MOVIE_ID, showtimeId, seats);
            OrderDetailResponse paid = payOrder(MEMBER, order.orderId(), "SUCCESS");
            assertEquals("PAID", paid.status(), auditorium + " 應可完成首筆 4 張付款");

            List<String> extraSeat = pickAvailableSeats(showtimeId, 1);
            assertThrows(TicketPurchaseRuleViolationException.class,
                    () -> memberOrderService.createOrder(MEMBER, MOVIE_ID, showtimeId, extraSeat),
                    auditorium + " 應阻擋同會員同場次第 5 張");
        }
    }

    @Test
    @DisplayName("同座位在下單階段即鎖位，第二筆下單應被拒絕")
    void shouldRejectSecondOrderWhenSeatAlreadyLocked() {
        String rival = "rival001";
        jdbcTemplate.update(
                "INSERT INTO members (nickname, password) VALUES (?, ?)",
                rival,
                "{noop}test123");

        String seat = pickAvailableSeats(1).get(0);
        OrderDetailResponse firstOrder = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, List.of(seat));
        assertThrows(TicketPurchaseConflictException.class,
                () -> memberOrderService.createOrder(rival, MOVIE_ID, SHOWTIME_ID, List.of(seat)));

        OrderDetailResponse paid = payOrder(MEMBER, firstOrder.orderId(), "SUCCESS");
        assertEquals("PAID", paid.status());
        assertEquals(1, countTicketsByShowtimeSeat(SHOWTIME_ID, seat));
    }

    @Test
    @DisplayName("10 名會員併發搶同一座位時，建單階段也不得超賣")
    void shouldPreventOversellUnderTenConcurrentMembers() throws Exception {
        String seat = pickAvailableSeats(1).get(0);
        int contenders = 10;
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(contenders);
        try {
            @SuppressWarnings("unchecked")
            Future<String>[] futures = new Future[contenders];
            for (int i = 0; i < contenders; i++) {
                String member = "load" + i;
                jdbcTemplate.update(
                        "INSERT INTO members (nickname, password) VALUES (?, ?)",
                        member,
                        "{noop}test123");
                futures[i] = executor.submit(() -> {
                    startLatch.await(5, TimeUnit.SECONDS);
                    try {
                        OrderDetailResponse created = memberOrderService.createOrder(
                                member,
                                MOVIE_ID,
                                SHOWTIME_ID,
                                List.of(seat));
                        return created.status();
                    } catch (TicketPurchaseConflictException | TicketPurchaseRuleViolationException ex) {
                        return "REJECTED";
                    }
                });
            }

            startLatch.countDown();
            int pendingCount = 0;
            for (Future<String> future : futures) {
                String result = future.get(15, TimeUnit.SECONDS);
                if ("PENDING".equals(result)) {
                    pendingCount++;
                }
            }

            assertEquals(1, pendingCount);
            assertEquals(1, countTicketsByShowtimeSeat(SHOWTIME_ID, seat));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("舊資料時間異常（00:00）時，訂單頁/會員頁仍應顯示一致的場次時間")
    void shouldKeepShowtimeDateTimeConsistentAcrossViews() {
        List<String> seats = pickAvailableSeats(1);
        OrderDetailResponse created = memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats);
        OrderDetailResponse paid = payOrder(MEMBER, created.orderId(), "SUCCESS");

        jdbcTemplate.update(
                "UPDATE member_tickets SET show_start_at = CAST(show_date AS TIMESTAMP) WHERE order_id = ?",
                paid.orderId());

        OrderDetailResponse detail = memberOrderQueryService.getOrder(MEMBER, paid.orderId());
        List<OrderSummaryResponse> orders = memberOrderQueryService.listPaidOrders(MEMBER);
        List<UpcomingBookingResponse> upcoming = memberOrderQueryService.listUpcomingBookings(MEMBER, 5);

        assertNotNull(detail.showStartAt(), "detail.showStartAt 不應為 null");
        assertFalse(orders.isEmpty(), "listOrders 不應為空");
        assertFalse(upcoming.isEmpty(), "listUpcomingBookings 不應為空");

        Instant fromDetail = detail.showStartAt();
        Instant fromOrders = orders.get(0).showStartAt();
        Instant fromUpcoming = upcoming.get(0).showStartAt();

        assertEquals(fromDetail, fromOrders, "訂單列表與詳情場次時間需一致");
        assertEquals(fromDetail, fromUpcoming, "會員頁 upcoming 與詳情場次時間需一致");

        LocalTime local = fromDetail.atZone(ZONE).toLocalTime().withSecond(0).withNano(0);
        assertEquals(LocalTime.of(8, 50), local, "場次時間應還原為 08:50，而非 00:00");
    }

    private void createOrderSideEffectOutboxTable() {
        jdbcTemplate.execute(
                "CREATE TABLE order_side_effect_outbox (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "event_key VARCHAR(160) NOT NULL UNIQUE, " +
                        "event_type VARCHAR(40) NOT NULL, " +
                        "member_id BIGINT NOT NULL, " +
                        "order_id BIGINT NOT NULL, " +
                        "amount INT NOT NULL DEFAULT 0, " +
                        "event_detail VARCHAR(500) NULL, " +
                        "happened_at TIMESTAMP NOT NULL, " +
                        "attempt_count INT NOT NULL DEFAULT 0, " +
                        "next_attempt_at TIMESTAMP NOT NULL, " +
                        "processed_at TIMESTAMP NULL, " +
                        "last_error VARCHAR(1000) NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
    }

    private OrderDetailResponse payOrder(String member, long orderId, String mode) {
        return memberOrderService.payOrder(member, orderId, PaymentMode.fromNullable(mode), null);
    }

    private void insertPaidTicket(long orderId, long memberId, Instant showStartAt) {
        jdbcTemplate.update(
                "INSERT INTO member_orders " +
                        "(id, member_id, movie_id, showtime_id, show_date, show_start_at, auditorium, total_qty, " +
                        "unit_price, total_price, status, created_at, paid_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 1, 300, 300, 'PAID', ?, ?)",
                orderId,
                memberId,
                MOVIE_ID,
                SHOWTIME_ID,
                Date.valueOf(showStartAt.atZone(ZONE).toLocalDate()),
                Timestamp.from(showStartAt),
                "1號廳",
                Timestamp.from(showStartAt.minusSeconds(600)),
                Timestamp.from(showStartAt.minusSeconds(300)));
        jdbcTemplate.update(
                "INSERT INTO member_tickets " +
                        "(order_id, member_id, movie_id, showtime_id, show_date, show_start_at, auditorium, seat_id) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                orderId,
                memberId,
                MOVIE_ID,
                SHOWTIME_ID,
                Date.valueOf(showStartAt.atZone(ZONE).toLocalDate()),
                Timestamp.from(showStartAt),
                "1號廳",
                "A01");
    }

    private OrderDetailResponse payOrder(String member, long orderId, String mode, String idempotencyKey) {
        return memberOrderService.payOrder(
                member,
                orderId,
                PaymentMode.fromNullable(mode),
                idempotencyKey);
    }

    private List<String> pickAvailableSeats(int count) {
        return pickAvailableSeats(SHOWTIME_ID, count);
    }

    private List<String> pickAvailableSeats(String showtimeId, int count) {
        List<String> seats = movieService.getShowtimeDetails(MOVIE_ID, showtimeId)
                .getSeatLayout()
                .getSeats()
                .stream()
                .filter(seat -> seat != null && !seat.isReserved())
                .map(SeatStatus::getSeatId)
                .limit(count)
                .toList();
        assertEquals(count, seats.size(), "可用座位不足，無法執行測試");
        return seats;
    }

    private int countTicketsByOrder(long orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member_tickets WHERE order_id = ?",
                Integer.class,
                orderId);
        return count == null ? 0 : count.intValue();
    }

    private int countOrdersWithStatus(String status) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member_orders WHERE status = ?",
                Integer.class,
                status);
        return count == null ? 0 : count;
    }

    private String orderStatus(long orderId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM member_orders WHERE id = ?",
                String.class,
                orderId);
    }

    private int countPaymentTransactions(long orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM payment_transactions WHERE order_id = ?",
                Integer.class,
                orderId);
        return count == null ? 0 : count.intValue();
    }

    private String paymentTransactionStatus(long orderId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM payment_transactions WHERE order_id = ? ORDER BY id DESC LIMIT 1",
                String.class,
                orderId);
    }

    private long pendingOutboxId(String eventKey) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM order_side_effect_outbox WHERE event_key = ? AND processed_at IS NULL",
                Long.class,
                eventKey);
    }

    private int outboxAttemptCount(long outboxId) {
        return jdbcTemplate.queryForObject(
                "SELECT attempt_count FROM order_side_effect_outbox WHERE id = ?",
                Integer.class,
                outboxId);
    }

    private int countProcessedOutboxEvents(String eventKey) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_side_effect_outbox WHERE event_key = ? AND processed_at IS NOT NULL",
                Integer.class,
                eventKey);
    }

    private int countNotifications(String eventKey) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE event_key = ?",
                Integer.class,
                eventKey);
    }

    private int countPointLedgerEvents(String eventKey) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member_point_ledger WHERE event_key = ?",
                Integer.class,
                eventKey);
    }

    private int pointBalanceOfMember(String nickname) {
        Integer points = jdbcTemplate.queryForObject(
                "SELECT COALESCE(pb.points_balance, 0) " +
                        "FROM members m LEFT JOIN member_point_balance pb ON pb.member_id = m.id " +
                        "WHERE m.nickname = ?",
                Integer.class,
                nickname);
        return points == null ? 0 : points.intValue();
    }

    private int pointLedgerSumOfMember(String nickname) {
        Integer points = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(l.points_delta), 0) " +
                        "FROM member_point_ledger l JOIN members m ON m.id = l.member_id WHERE m.nickname = ?",
                Integer.class,
                nickname);
        return points == null ? 0 : points.intValue();
    }

    private int countTicketsByShowtimeSeat(String showtimeId, String seatId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member_tickets WHERE showtime_id = ? AND seat_id = ?",
                Integer.class,
                showtimeId,
                seatId);
        return count == null ? 0 : count.intValue();
    }

    private int countMemberTicketsForShowtime(String nickname, String showtimeId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member_tickets mt JOIN members m ON m.id = mt.member_id " +
                        "WHERE m.nickname = ? AND mt.showtime_id = ?",
                Integer.class,
                nickname,
                showtimeId);
        return count == null ? 0 : count.intValue();
    }

    private Callable<String> createConcurrently(List<String> seats, CountDownLatch startLatch) {
        return () -> {
            startLatch.await(5, TimeUnit.SECONDS);
            try {
                return memberOrderService.createOrder(MEMBER, MOVIE_ID, SHOWTIME_ID, seats).status();
            } catch (TicketPurchaseConflictException | TicketPurchaseRuleViolationException ex) {
                return "REJECTED";
            }
        };
    }

    private Callable<String> payConcurrently(String member, long orderId, CountDownLatch startLatch) {
        return () -> {
            startLatch.await(5, TimeUnit.SECONDS);
            try {
                return payOrder(member, orderId, "SUCCESS").status();
            } catch (TicketPurchaseConflictException | TicketPurchaseRuleViolationException ex) {
                return "REJECTED";
            }
        };
    }

    private static void setTestClock(Instant instant) throws Exception {
        Field field = AppClock.class.getDeclaredField("clock");
        field.setAccessible(true);
        field.set(null, Clock.fixed(instant, ZONE));
    }

    private static void resetClock() throws Exception {
        Field field = AppClock.class.getDeclaredField("clock");
        field.setAccessible(true);
        field.set(null, Clock.system(ZONE));
    }
}
