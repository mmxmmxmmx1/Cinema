package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.lang.reflect.Field;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.example.cinema.config.AppClock;
import com.example.cinema.service.MovieService;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Clock.InstallOptions;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.WaitUntilState;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "browser.e2e", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("瀏覽器 E2E（Playwright）登入與登出流程")
class BrowserAuthE2EPlaywrightTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MovieService movieService;

    private Playwright playwright;
    private Browser browser;
    private BrowserContext context;
    private Page page;

    @BeforeAll
    void startBrowser() {
        Map<String, String> env = new HashMap<>(System.getenv());
        env.putIfAbsent("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1");
        playwright = Playwright.create(new Playwright.CreateOptions().setEnv(env));
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterAll
    void stopBrowser() {
        if (context != null) {
            context.close();
        }
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    void setUpSchemaAndPage() throws Exception {
        setTestClock(ZonedDateTime.of(2026, 2, 12, 7, 10, 0, 0, ZONE).toInstant());
        resetAuthSchema();
        context = browser.newContext();
        page = context.newPage();
        page.setDefaultTimeout(10_000);
    }

    @AfterEach
    void tearDownPage() throws Exception {
        if (context != null) {
            context.close();
            context = null;
            page = null;
        }
        resetClock();
    }

    @Test
    @DisplayName("電影目錄服務暫停時，首頁應顯示繁中提示")
    void homepageShouldLocalizeMovieApiOutage() {
        page.route("**/api/movies", route -> route.fulfill(new Route.FulfillOptions()
                .setStatus(503)
                .setContentType("text/plain")
                .setBody("Service unavailable")));

        navigate(baseUrl("/"));
        var error = page.locator(".error-state");
        error.waitFor();
        assertEquals("暫時無法載入電影列表，請稍後再試。", error.innerText());
    }

    @Test
    @DisplayName("會員應可從登入頁登入並成功登出")
    void memberShouldLoginAndLogout() {
        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");

        page.waitForURL("**/member");
        assertTrue(page.url().contains("/member"));
        assertTrue(page.locator("body").innerText().contains("很好睡電影院會員專區"));

        page.click("button:has-text('登出會員')");
        page.waitForURL("**/member/login");
        assertTrue(page.url().contains("/member/login"));
    }

    @Test
    @DisplayName("會員導覽應顯示最新未讀數並在標記後立即更新")
    void memberNavigationShouldRefreshUnreadNotificationCount() {
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?",
                Long.class,
                "test123");
        jdbcTemplate.update(
                "INSERT INTO notifications (member_id, category, title, message, created_at) VALUES (?, 'ORDER', ?, ?, ?)",
                memberId,
                "訂單通知一",
                "第一則未讀通知",
                Timestamp.from(AppClock.nowInstant()));
        jdbcTemplate.update(
                "INSERT INTO notifications (member_id, category, title, message, created_at) VALUES (?, 'PAYMENT', ?, ?, ?)",
                memberId,
                "付款通知二",
                "第二則未讀通知",
                Timestamp.from(AppClock.nowInstant()));

        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");
        page.waitForURL("**/member");

        assertEquals("2", page.locator(".member-nav-badge").innerText());
        page.click(".member-nav a[href='/member/notifications']");
        page.waitForURL("**/member/notifications");
        assertEquals("2", page.locator(".member-nav-badge").innerText());

        page.locator("button:has-text('標記已讀')").first().click();
        page.locator(".member-flash.success").waitFor();
        assertEquals("1", page.locator(".member-nav-badge").innerText());

        page.click("button:has-text('全部標記為已讀')");
        page.locator(".member-flash.success").waitFor();
        assertEquals(0, page.locator(".member-nav-badge").count());
    }

    @Test
    @DisplayName("點數負債應顯示負餘額並停用兌換表單")
    void pointDebtShouldRemainVisibleAndBlockRedemptionForm() {
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?",
                Long.class,
                "test123");
        jdbcTemplate.update(
                "INSERT INTO member_point_balance (member_id, points_balance) VALUES (?, ?)",
                memberId,
                -50);

        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");
        page.waitForURL("**/member");
        navigate(baseUrl("/member/points"));

        assertTrue(page.locator("body").innerText().contains("-50 點"));
        assertTrue(page.locator(".member-error-text").allInnerTexts().stream()
                .anyMatch(text -> text.contains("50 點負債")));
        assertEquals(0, page.locator("form[action='/member/points/redeem']").count());
    }

    @Test
    @DisplayName("座位按鈕應公開可選狀態並停用已售座位")
    void seatButtonsShouldExposeAccessibleStates() {
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?",
                Long.class,
                "test123");
        Instant showStartAt = movieService.resolveShowStartInstant("mv-02", "mv-02-st1");
        String auditorium = movieService.getShowtime("mv-02", "mv-02-st1").orElseThrow().getAuditorium();
        jdbcTemplate.update(
                "INSERT INTO member_tickets " +
                        "(order_id, member_id, movie_id, showtime_id, show_date, show_start_at, auditorium, seat_id) " +
                        "VALUES (NULL, ?, 'mv-02', 'mv-02-st1', ?, ?, ?, 'A01')",
                memberId,
                Date.valueOf(showStartAt.atZone(ZONE).toLocalDate()),
                Timestamp.from(showStartAt),
                auditorium);

        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");
        page.waitForURL("**/member");
        navigate(baseUrl("/movies/mv-02/showtimes/mv-02-st1"));
        page.locator(".seat-selection-layout").waitFor();

        assertTrue(page.locator("button.seat.reserved").first().isDisabled());
        assertTrue(page.locator("button.seat.reserved").first().getAttribute("aria-label").contains("已售出"));

        var available = page.locator("button.seat.available").first();
        assertEquals("false", available.getAttribute("aria-pressed"));
        assertTrue(available.getAttribute("aria-label").contains("可選取"));
        available.click();
        assertEquals("true", available.getAttribute("aria-pressed"));
        assertTrue(available.getAttribute("aria-label").contains("已選取"));
    }

    @Test
    @DisplayName("首頁輪播暫停後不得自行換頁")
    void carouselPauseControlShouldStopAutomaticAdvance() {
        navigate(baseUrl("/"));
        page.locator(".hero-autoplay-toggle").waitFor();
        page.click(".hero-autoplay-toggle");
        assertEquals("true", page.locator(".hero-autoplay-toggle").getAttribute("aria-pressed"));
        String activeSlide = page.locator(".hero-dot[aria-current='true']").getAttribute("aria-label");

        page.waitForTimeout(5_000);

        assertEquals(activeSlide, page.locator(".hero-dot[aria-current='true']").getAttribute("aria-label"));
    }

    @Test
    @DisplayName("員工應可從登入頁登入並成功登出")
    void employeeShouldLoginAndLogout() {
        navigate(baseUrl("/employee/login"));
        page.fill("input[name='username']", "emp01");
        page.fill("input[name='password']", "emp01");
        page.click("button[type='submit']");

        page.waitForURL("**/employee");
        assertTrue(page.url().contains("/employee"));
        assertTrue(page.locator("body").innerText().contains("很好睡電影院員工後台"));

        page.click("button:has-text('登出員工帳號')");
        page.waitForURL("**/employee/login");
        assertTrue(page.url().contains("/employee/login"));
    }

    @Test
    @DisplayName("SPA 背景輪詢不得延長會員閒置時間，滿十分鐘應登出")
    void spaBackgroundPollingShouldNotPreventIdleLogout() {
        loginMember();
        AtomicInteger bookingPolls = new AtomicInteger();
        AtomicInteger bookingPollsWithCookie = new AtomicInteger();
        AtomicInteger logoutRequests = new AtomicInteger();
        page.onRequest(request -> {
            String path = URI.create(request.url()).getPath();
            if ("/api/movies/booking-window".equals(path)) {
                bookingPolls.incrementAndGet();
                if (request.headerValue("cookie") != null) {
                    bookingPollsWithCookie.incrementAndGet();
                }
            }
            if ("/member/logout".equals(path)) {
                logoutRequests.incrementAndGet();
            }
        });

        page.clock().install();
        navigate(baseUrl("/"));
        waitForSpaMember(page);

        page.clock().runFor(599_000);

        assertTrue(memberAuthenticated(page));
        assertEquals(0, logoutRequests.get());
        assertTrue(bookingPolls.get() >= 10, "虛擬十分鐘內應發生多次背景輪詢");
        assertEquals(0, bookingPollsWithCookie.get(), "公開背景輪詢不得攜帶 session cookie");

        page.clock().runFor(2_000);
        page.waitForCondition(() -> logoutRequests.get() == 1);

        assertFalse(memberAuthenticated(page));
        assertEquals(1, logoutRequests.get());
    }

    @Test
    @DisplayName("SPA 真實使用者活動應重新計算十分鐘閒置時間")
    void spaUserActivityShouldResetIdleDeadline() {
        loginMember();
        AtomicInteger activityRequests = new AtomicInteger();
        AtomicInteger logoutRequests = new AtomicInteger();
        page.onRequest(request -> {
            String path = URI.create(request.url()).getPath();
            if ("/member/activity".equals(path)) {
                activityRequests.incrementAndGet();
            }
            if ("/member/logout".equals(path)) {
                logoutRequests.incrementAndGet();
            }
        });

        page.clock().install();
        navigate(baseUrl("/"));
        waitForSpaMember(page);
        page.waitForCondition(() -> activityRequests.get() >= 1);

        page.clock().runFor(9 * 60 * 1000L);
        page.dispatchEvent("body", "pointerdown");
        page.waitForCondition(() -> activityRequests.get() >= 2);
        page.clock().runFor(2 * 60 * 1000L);

        assertTrue(memberAuthenticated(page));
        assertEquals(0, logoutRequests.get());

        page.clock().runFor(8 * 60 * 1000L + 1_000L);
        page.waitForCondition(() -> logoutRequests.get() == 1);

        assertFalse(memberAuthenticated(page));
    }

    @Test
    @DisplayName("SPA 另一分頁的使用者活動應同步延後閒置登出")
    void spaCrossTabActivityShouldResetIdleDeadline() {
        loginMember();
        long virtualStart = Instant.parse("2026-02-12T00:00:00Z").toEpochMilli();
        page.clock().install(new InstallOptions().setTime(virtualStart));
        navigate(baseUrl("/"));
        waitForSpaMember(page);

        Page secondPage = context.newPage();
        secondPage.setDefaultTimeout(10_000);
        AtomicInteger secondPageLogoutRequests = new AtomicInteger();
        secondPage.onRequest(request -> {
            if ("/member/logout".equals(URI.create(request.url()).getPath())) {
                secondPageLogoutRequests.incrementAndGet();
            }
        });

        try {
            secondPage.clock().install(new InstallOptions().setTime(virtualStart));
            navigate(secondPage, baseUrl("/"));
            waitForSpaMember(secondPage);
            secondPage.evaluate("""
                    () => {
                      window.__cinemaActivityStorageEvents = 0;
                      window.addEventListener('storage', (event) => {
                        if (event.key === 'cinema:last-user-activity') {
                          window.__cinemaActivityStorageEvents += 1;
                        }
                      });
                    }
                    """);

            secondPage.clock().runFor(9 * 60 * 1000L);
            page.clock().setSystemTime(virtualStart + 9 * 60 * 1000L);
            long previousActivityAt = ((Number) secondPage.evaluate(
                    "Number(localStorage.getItem('cinema:last-user-activity'))")).longValue();
            page.dispatchEvent("body", "pointerdown");
            secondPage.waitForCondition(() -> ((Number) secondPage.evaluate(
                    "Number(localStorage.getItem('cinema:last-user-activity'))")).longValue() > previousActivityAt);
            secondPage.waitForCondition(() -> ((Number) secondPage.evaluate(
                    "window.__cinemaActivityStorageEvents || 0")).intValue() >= 1);

            secondPage.clock().runFor(2 * 60 * 1000L);
            assertTrue(memberAuthenticated(secondPage));
            assertEquals(0, secondPageLogoutRequests.get());

            secondPage.clock().runFor(8 * 60 * 1000L + 1_000L);
            secondPage.waitForCondition(() -> secondPageLogoutRequests.get() == 1);
            assertFalse(memberAuthenticated(secondPage));
        } finally {
            secondPage.close();
        }
    }

    @Test
    @DisplayName("未登入直接開啟 movies 深連結應導回首頁")
    void anonymousMoviesDeepLinkShouldRedirectHome() {
        navigate(baseUrl("/movies/mv-01"));
        waitForPath("/");
        assertEquals("/", currentPath());
    }

    @Test
    @DisplayName("未登入直接開啟 checkout 深連結應導回首頁")
    void anonymousCheckoutDeepLinkShouldRedirectHome() {
        navigate(baseUrl("/checkout/mv-01/showtimes/mv-01-st1"));
        waitForPath("/");
        assertEquals("/", currentPath());
    }

    @Test
    @DisplayName("未登入直接開啟 orders 深連結應導回首頁")
    void anonymousOrdersDeepLinkShouldRedirectHome() {
        navigate(baseUrl("/orders/123"));
        waitForPath("/");
        assertEquals("/", currentPath());
    }

    @Test
    @DisplayName("未登入選位後應登入並返回原結帳資料")
    void anonymousSeatSelectionShouldResumeCheckoutAfterLogin() {
        navigate(baseUrl("/"));
        page.locator(".movie-card a:has-text('詳閱場次')").first().click();
        page.locator("a:has-text('選擇座位')").first().click();
        page.locator("button.seat.available").first().click();
        String selectedSeat = page.locator("button.seat.selected").first().innerText();
        page.click("button:has-text('確認訂票')");

        page.waitForURL("**/member/login?returnTo=*");
        assertTrue(page.url().contains("returnTo=%2Fcheckout%2F"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");

        page.waitForURL("**/checkout/*/showtimes/*");
        page.locator("h2:has-text('結帳')").waitFor();
        assertTrue(page.locator(".movie-detail-card").innerText().contains(selectedSeat));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member_orders", Integer.class));
    }

    @Test
    @DisplayName("登入期間座位被占用時應拒絕舊草稿並要求重新選位")
    void resumedCheckoutShouldRejectSeatTakenDuringLogin() {
        navigate(baseUrl("/"));
        page.locator(".movie-card").nth(1).locator("a:has-text('詳閱場次')").click();
        page.locator("a:has-text('選擇座位')").first().click();
        page.locator("button.seat.available").first().click();
        page.click("button:has-text('確認訂票')");
        page.waitForURL("**/member/login?returnTo=*");

        String checkoutPath = (String) page.evaluate(
                "JSON.parse(sessionStorage.getItem('pendingCheckout')).returnTo");
        String seatId = (String) page.evaluate(
                "JSON.parse(sessionStorage.getItem('pendingCheckout')).seatIds[0]");
        String[] pathParts = checkoutPath.split("/");
        String movieId = pathParts[2];
        String showtimeId = pathParts[4];
        Instant showStartAt = movieService.resolveShowStartInstant(movieId, showtimeId);
        String auditorium = movieService.getShowtime(movieId, showtimeId).orElseThrow().getAuditorium();
        long memberId = jdbcTemplate.queryForObject(
                "SELECT id FROM members WHERE nickname = ?", Long.class, "test123");
        jdbcTemplate.update(
                "INSERT INTO member_tickets " +
                        "(order_id, member_id, movie_id, showtime_id, show_date, show_start_at, auditorium, seat_id) " +
                        "VALUES (NULL, ?, ?, ?, ?, ?, ?, ?)",
                memberId,
                movieId,
                showtimeId,
                Date.valueOf(showStartAt.atZone(ZONE).toLocalDate()),
                Timestamp.from(showStartAt),
                auditorium,
                seatId);

        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");

        page.waitForURL("**/checkout/*/showtimes/*");
        page.locator(".error-state").waitFor();
        assertTrue(page.locator(".error-state").innerText().contains("已被預訂"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member_orders", Integer.class));
    }

    @Test
    @DisplayName("付款失敗後改為成功應重試同一筆訂單")
    void failedPaymentShouldRetryTheSameOrder() {
        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");
        page.waitForURL("**/member");

        page.evaluate("sessionStorage.setItem('pendingCheckout', JSON.stringify({" +
                "returnTo:'/checkout/mv-02/showtimes/mv-02-st1',seatIds:['A01']}))");
        navigate(baseUrl("/checkout/mv-02/showtimes/mv-02-st1"));
        page.locator("h2:has-text('結帳')").waitFor();

        page.selectOption("select", "FAILED");
        page.click("button:has-text('確認付款')");
        page.locator(".state-message-error").waitFor();
        String paymentError = page.locator(".state-message-error").innerText();
        assertTrue(paymentError.contains("付款未完成"), () -> "實際付款錯誤訊息: " + paymentError);

        Long orderId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM member_orders", Long.class);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member_orders", Integer.class));
        assertEquals(
                "FAILED",
                jdbcTemplate.queryForObject("SELECT status FROM member_orders WHERE id = ?", String.class, orderId));

        navigate(baseUrl("/member/orders"));
        page.locator("a:has-text('繼續付款')").first().click();
        page.waitForURL("**/checkout/mv-02/showtimes/mv-02-st1?orderId=" + orderId);
        page.locator("h2:has-text('結帳')").waitFor();
        assertTrue(page.locator(".state-message-error").innerText().contains("上次付款未完成"));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member_orders", Integer.class));

        page.selectOption("select", "SUCCESS");
        page.click("button:has-text('確認付款')");
        page.locator(".state-message-success").waitFor();
        assertTrue(page.locator(".state-message-success").innerText().contains("付款成功"));

        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member_orders", Integer.class));
        assertEquals(
                "PAID",
                jdbcTemplate.queryForObject("SELECT status FROM member_orders WHERE id = ?", String.class, orderId));
        assertEquals(
                2,
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM payment_transactions WHERE order_id = ?",
                        Integer.class,
                        orderId));
    }

    @Test
    @DisplayName("手機座位頁不應讓整頁橫向溢位，帳號列不應遮擋內容")
    void mobileSeatPageShouldContainOverflowAndKeepAccountBarInFlow() {
        page.setViewportSize(390, 844);
        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");
        page.waitForURL("**/member");

        navigate(baseUrl("/movies/mv-02"));
        page.locator(".movie-detail-card").waitFor();
        page.evaluate("window.scrollTo(0, document.documentElement.scrollHeight)");
        assertTrue(((Number) page.evaluate("window.scrollY")).intValue() > 0);
        page.locator("a:has-text('選擇座位')").first().click();
        page.locator(".seat-selection-layout").waitFor();
        assertEquals(0, ((Number) page.evaluate("window.scrollY")).intValue());

        int viewportWidth = ((Number) page.evaluate("window.innerWidth")).intValue();
        int documentWidth = ((Number) page.evaluate("document.documentElement.scrollWidth")).intValue();
        assertEquals(390, viewportWidth);
        assertTrue(
                documentWidth <= viewportWidth,
                () -> "手機頁面不得橫向溢位: document=" + documentWidth + ", viewport=" + viewportWidth);

        assertTrue(Boolean.TRUE.equals(page.evaluate("""
                () => {
                  const bar = document.querySelector('.site-utility-bar').getBoundingClientRect();
                  const back = document.querySelector('.back-link').getBoundingClientRect();
                  return bar.bottom <= back.top;
                }
                """)), "帳號列不得遮住座位頁返回按鈕");

        assertTrue(Boolean.TRUE.equals(page.evaluate("""
                () => {
                  const scroller = document.querySelector('.seat-map-scroll');
                  const rect = scroller.getBoundingClientRect();
                  const overflow = getComputedStyle(scroller).overflowX;
                  return overflow === 'auto'
                    && scroller.scrollWidth > scroller.clientWidth
                    && rect.left >= 0
                    && rect.right <= window.innerWidth;
                }
                """)), "座位圖應將橫向捲動限制在自己的容器內");

        page.click("button[aria-label='會員專區選單']");
        page.locator(".floating-menu").waitFor();

        navigate(baseUrl("/"));
        page.locator(".hero-label").waitFor();
        assertTrue(Boolean.TRUE.equals(page.evaluate("""
                () => {
                  const bar = document.querySelector('.site-utility-bar').getBoundingClientRect();
                  const label = document.querySelector('.hero-label').getBoundingClientRect();
                  return bar.bottom <= label.top;
                }
                """)), "帳號列不得遮住首頁標籤");
        assertTrue(Boolean.TRUE.equals(page.evaluate("""
                () => document.querySelector('.movie-grid').getBoundingClientRect().top < window.innerHeight
                """)), "手機首屏底部應露出電影清單，讓使用者知道下方仍有內容");
    }

    private void navigate(String url) {
        page.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
    }

    private void navigate(Page targetPage, String url) {
        targetPage.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
    }

    private void loginMember() {
        navigate(baseUrl("/member/login"));
        page.fill("input[name='username']", "test123");
        page.fill("input[name='password']", "test123");
        page.click("button[type='submit']");
        page.waitForURL("**/member");
    }

    private void waitForSpaMember(Page targetPage) {
        targetPage.locator("button[aria-label='會員專區選單']:has-text('test123')").waitFor();
    }

    private boolean memberAuthenticated(Page targetPage) {
        return Boolean.TRUE.equals(targetPage.evaluate("""
                async () => {
                  const response = await fetch('/api/auth/member', { credentials: 'same-origin' });
                  const body = response.ok ? await response.json() : null;
                  return !!(body && body.member);
                }
                """));
    }

    private String baseUrl(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private String currentPath() {
        return URI.create(page.url()).getPath();
    }

    private void waitForPath(String expectedPath) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            if (expectedPath.equals(currentPath())) {
                return;
            }
            page.waitForTimeout(100);
        }
    }

    private void resetAuthSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS audit_logs");
        jdbcTemplate.execute("DROP TABLE IF EXISTS order_side_effect_outbox");
        jdbcTemplate.execute("DROP TABLE IF EXISTS notifications");
        jdbcTemplate.execute("DROP TABLE IF EXISTS payment_transactions");
        jdbcTemplate.execute("DROP TABLE IF EXISTS payment_idempotency");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_tickets");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_order_items");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_orders");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_screening_quota_slots");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_point_ledger");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_point_balance");
        jdbcTemplate.execute("DROP TABLE IF EXISTS member_point_redemptions");
        jdbcTemplate.execute("DROP TABLE IF EXISTS employee");
        jdbcTemplate.execute("DROP TABLE IF EXISTS roles");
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
                "CREATE TABLE roles (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "code VARCHAR(32) NOT NULL UNIQUE, " +
                        "name VARCHAR(100) NOT NULL, " +
                        "description VARCHAR(255), " +
                        "level INT NOT NULL)");

        jdbcTemplate.execute(
                "CREATE TABLE employee (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                        "nickname VARCHAR(100) NOT NULL UNIQUE, " +
                        "first_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "last_name VARCHAR(100) NOT NULL DEFAULT '', " +
                        "email VARCHAR(255), " +
                        "phone VARCHAR(50), " +
                        "password VARCHAR(255) NOT NULL, " +
                        "role_id BIGINT NOT NULL, " +
                        "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "CONSTRAINT fk_employee_role FOREIGN KEY (role_id) REFERENCES roles(id))");

        jdbcTemplate.execute(
                "CREATE TABLE member_orders (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, member_id BIGINT NOT NULL, " +
                        "movie_id VARCHAR(50) NOT NULL, showtime_id VARCHAR(50) NOT NULL, " +
                        "show_date DATE NULL, show_start_at TIMESTAMP NULL, duration_minutes INT NOT NULL DEFAULT 0, auditorium VARCHAR(100) NOT NULL, " +
                        "total_qty INT NOT NULL, unit_price INT NOT NULL DEFAULT 300, total_price INT NOT NULL, " +
                        "status VARCHAR(20) NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                        "paid_at TIMESTAMP NULL, cancelled_at TIMESTAMP NULL, failed_at TIMESTAMP NULL, " +
                        "expired_at TIMESTAMP NULL, failure_reason VARCHAR(255) NULL, " +
                        "payment_attempts INT NOT NULL DEFAULT 0, payment_reference VARCHAR(100) NULL, " +
                        "payment_mode VARCHAR(20) NULL, updated_at TIMESTAMP NULL)");
        jdbcTemplate.execute(
                "CREATE TABLE member_order_items (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT NOT NULL, seat_id VARCHAR(10) NOT NULL)");
        jdbcTemplate.execute(
                "CREATE TABLE member_tickets (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT NULL, member_id BIGINT NOT NULL, " +
                        "movie_id VARCHAR(50) NOT NULL, showtime_id VARCHAR(50) NOT NULL, show_date DATE NOT NULL, " +
                        "show_start_at TIMESTAMP NOT NULL, auditorium VARCHAR(100) NOT NULL, seat_id VARCHAR(10) NOT NULL, " +
                        "purchased_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (movie_id, show_start_at, showtime_id, seat_id))");
        jdbcTemplate.execute(
                "CREATE TABLE member_screening_quota_slots (" +
                        "member_id BIGINT NOT NULL, movie_id VARCHAR(50) NOT NULL, showtime_id VARCHAR(50) NOT NULL, " +
                        "show_start_at TIMESTAMP NOT NULL, slot_no TINYINT NOT NULL, order_id BIGINT NOT NULL, " +
                        "PRIMARY KEY (member_id, movie_id, showtime_id, show_start_at, slot_no))");
        jdbcTemplate.execute(
                "CREATE TABLE payment_transactions (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT NOT NULL, member_id BIGINT NOT NULL, " +
                        "amount INT NOT NULL, mode VARCHAR(20) NOT NULL, gateway VARCHAR(50) NOT NULL, " +
                        "status VARCHAR(20) NOT NULL, reference VARCHAR(100), error_message VARCHAR(255), " +
                        "requested_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, completed_at TIMESTAMP NULL)");
        jdbcTemplate.execute(
                "CREATE TABLE payment_idempotency (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, member_id BIGINT NOT NULL, order_id BIGINT NOT NULL, " +
                        "idempotency_key VARCHAR(120) NOT NULL, status VARCHAR(20) NOT NULL, " +
                        "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                        "UNIQUE (member_id, order_id, idempotency_key))");
        jdbcTemplate.execute(
                "CREATE TABLE notifications (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, member_id BIGINT NOT NULL, category VARCHAR(30) NOT NULL, " +
                        "event_key VARCHAR(160) NULL UNIQUE, title VARCHAR(150) NOT NULL, " +
                        "message VARCHAR(500) NOT NULL, read_at TIMESTAMP NULL, " +
                        "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE order_side_effect_outbox (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, event_key VARCHAR(160) NOT NULL UNIQUE, " +
                        "event_type VARCHAR(40) NOT NULL, member_id BIGINT NOT NULL, order_id BIGINT NOT NULL, " +
                        "amount INT NOT NULL DEFAULT 0, event_detail VARCHAR(500) NULL, happened_at TIMESTAMP NOT NULL, " +
                        "attempt_count INT NOT NULL DEFAULT 0, next_attempt_at TIMESTAMP NOT NULL, " +
                        "processed_at TIMESTAMP NULL, last_error VARCHAR(1000) NULL, " +
                        "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE audit_logs (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_type VARCHAR(30) NOT NULL, actor_id VARCHAR(100), " +
                        "action VARCHAR(50) NOT NULL, target_type VARCHAR(30), target_id VARCHAR(100), " +
                        "result VARCHAR(20) NOT NULL, detail VARCHAR(1000), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE member_point_balance (member_id BIGINT PRIMARY KEY, points_balance INT NOT NULL DEFAULT 0, " +
                        "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE member_point_ledger (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, member_id BIGINT NOT NULL, event_key VARCHAR(100) UNIQUE, " +
                        "event_type VARCHAR(20) NOT NULL, ref_order_id BIGINT NULL, ref_redemption_id BIGINT NULL, " +
                        "amount INT NOT NULL, points_delta INT NOT NULL, description VARCHAR(255) NOT NULL, " +
                        "happened_at TIMESTAMP NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbcTemplate.execute(
                "CREATE TABLE member_point_redemptions (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, member_id BIGINT NOT NULL, reward_code VARCHAR(50) NOT NULL, " +
                        "reward_name VARCHAR(100) NOT NULL, points_spent INT NOT NULL, note VARCHAR(255), " +
                        "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.update(
                "INSERT INTO roles (code, name, description, level) VALUES (?, ?, ?, ?)",
                "EMPLOYEE",
                "Employee",
                "Employee role",
                10);
        jdbcTemplate.update(
                "INSERT INTO roles (code, name, description, level) VALUES (?, ?, ?, ?)",
                "IT",
                "IT",
                "IT role",
                20);
        jdbcTemplate.update(
                "INSERT INTO roles (code, name, description, level) VALUES (?, ?, ?, ?)",
                "MANAGER",
                "Manager",
                "Manager role",
                30);
        jdbcTemplate.update(
                "INSERT INTO roles (code, name, description, level) VALUES (?, ?, ?, ?)",
                "ADMIN",
                "Admin",
                "Admin role",
                40);

        jdbcTemplate.update(
                "INSERT INTO members (nickname, password) VALUES (?, ?)",
                "test123",
                "{noop}test123");

        jdbcTemplate.update(
                "INSERT INTO employee (nickname, password, role_id) VALUES (?, ?, (SELECT id FROM roles WHERE code = 'EMPLOYEE'))",
                "emp01",
                "{noop}emp01");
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
