package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("首頁 UI 合約測試")
class HomeUiContractTest {

    @Test
    @DisplayName("SPA 背景輪詢不得攜帶 session，並應追蹤真實使用者活動")
    void shouldKeepBackgroundPollingFromExtendingAuthenticatedSession() throws IOException {
        String sharedJs = read("frontend/src/modules/spa-shared.js");

        assertTrue(sharedJs.contains("fetch('/api/movies/booking-window', { credentials: 'omit' })"));
        assertTrue(sharedJs.contains("SESSION_IDLE_LIMIT_MS = 10 * 60 * 1000"));
        assertTrue(sharedJs.contains("SESSION_ACTIVITY_STORAGE_KEY = 'cinema:last-user-activity'"));
        assertTrue(sharedJs.contains("window.addEventListener('storage', this.storageActivityHandler)"));
        assertTrue(sharedJs.contains("endpoints.push('/member/activity')"));
        assertTrue(sharedJs.contains("endpoints.push('/employee/activity')"));
    }

    @Test
    @DisplayName("主標語應只在 hero 標題區顯示一次，不可出現在每張海報內容")
    void shouldKeepHeroTaglineSinglePlacement() throws IOException {
        String sharedJs = read("frontend/src/modules/spa-shared.js");

        assertTrue(sharedJs.contains("<p class=\"hero-tagline\">每個顧客都可以睡得很安穩</p>"));
        assertTrue(sharedJs.contains("<p v-if=\"slide.subtitle\" class=\"hero-slide-subtitle\">{{ slide.subtitle }}</p>"));
        assertFalse(sharedJs.contains("style=\"color: #0044BB;\""));
        assertEquals(1, countOccurrences(sharedJs, "每個顧客都可以睡得很安穩"));
    }

    @Test
    @DisplayName("Hero/Carousel 應使用集中化 CSS 變數，避免樣式分散")
    void shouldUseCentralizedHeroCssVariables() throws IOException {
        String css = read("src/main/resources/static/css/styles.css");
        assertTrue(css.contains("--hero-carousel-height"));
        assertTrue(css.contains("--hero-slide-crop-scale"));
        assertTrue(css.contains("--hero-tagline-color"));
        assertTrue(css.contains("height: var(--hero-carousel-height);"));
        assertTrue(css.contains("transform: scale(var(--hero-slide-crop-scale));"));
        assertTrue(css.contains(".hero-tagline"));
    }

    @Test
    @DisplayName("首頁輪播應支援10部電影而非只顯示5部")
    void shouldSupportTenMoviesInCarousel() throws IOException {
        String appJs = read("frontend/src/app.js");
        String appPagesJs = read("frontend/src/modules/app-pages.js");
        String combined = appJs + "\n" + appPagesJs;
        assertTrue(combined.contains(
                "const preferredOrder = ['mv-01', 'mv-02', 'mv-03', 'mv-04', 'mv-05', 'mv-06', 'mv-07', 'mv-08', 'mv-09', 'mv-10'];"));
        assertTrue(combined.contains(".slice(0, 10);"));
    }

    @Test
    @DisplayName("登入與員工頁面應避免行內 script/event handler")
    void shouldAvoidInlineScriptsAndInlineHandlers() throws IOException {
        List<String> templates = List.of(
                "src/main/resources/templates/member-login.html",
                "src/main/resources/templates/employee-login.html",
                "src/main/resources/templates/member.html",
                "src/main/resources/templates/employee.html",
                "src/main/resources/templates/admin.html",
                "src/main/resources/templates/manager.html",
                "src/main/resources/templates/it.html",
                "src/main/resources/templates/employee-checklist.html",
                "src/main/resources/templates/admin-showtimes.html");

        for (String template : templates) {
            String html = read(template);
            assertFalse(html.contains("<script>"), "inline <script> should not exist: " + template);
            assertFalse(html.contains("onchange="), "inline onchange should not exist: " + template);
            if (template.endsWith("/member.html")) {
                assertTrue(html.contains("fragments/member :: session-support"),
                        "member session fragment missing: " + template);
            } else {
                assertTrue(html.contains("legacy-pages.js"), "legacy-pages module missing: " + template);
            }
        }
        assertTrue(read("src/main/resources/templates/fragments/member.html").contains("legacy-pages.js"));
    }

    @Test
    @DisplayName("首頁應由 vendor-loader 載入 Vue 套件，避免行內 onerror")
    void shouldUseVendorLoaderWithoutInlineOnerror() throws IOException {
        String indexHtml = read("src/main/resources/static/index.html");
        assertTrue(indexHtml.contains("/js/modules/vendor-loader.js"));
        assertFalse(indexHtml.contains("onerror="));
    }

    @Test
    @DisplayName("vendor-loader 應使用本機 runtime-only Vue，不依賴外部 CDN")
    void shouldUseLocalWebjarsInsteadOfExternalCdn() throws IOException {
        String loaderJs = read("frontend/src/modules/vendor-loader.js");
        assertTrue(loaderJs.contains("/js/vendor/vue.runtime.global.prod.js"));
        assertFalse(loaderJs.contains("/js/vendor/vue.global.prod.js"));
        assertFalse(loaderJs.contains("unpkg.com"));
        assertFalse(loaderJs.contains("cdn.jsdelivr.net"));
        assertFalse(loaderJs.contains(".innerHTML ="));
    }

    @Test
    @DisplayName("SPA 生成檔應預編譯模板且全站 CSP 不得允許 unsafe-eval")
    void shouldUsePrecompiledVueWithStrictCsp() throws IOException {
        List<String> generatedScripts = List.of(
                "src/main/resources/static/js/app.js",
                "src/main/resources/static/js/modules/spa-shared.js",
                "src/main/resources/static/js/modules/app-pages.js");
        for (String script : generatedScripts) {
            String content = read(script);
            assertTrue(content.startsWith("/* Generated by npm run build"), "generated banner missing: " + script);
            assertFalse(content.contains("template:"), "runtime template remains: " + script);
            assertFalse(content.contains("new Function("), "runtime compiler remains: " + script);
        }

        Path vendorDirectory = Path.of("src/main/resources/static/js/vendor");
        assertTrue(Files.exists(vendorDirectory.resolve("vue.runtime.global.prod.js")));
        assertTrue(Files.exists(vendorDirectory.resolve("vue.runtime.global.js")));
        assertFalse(Files.exists(vendorDirectory.resolve("vue.global.prod.js")));
        assertFalse(Files.exists(vendorDirectory.resolve("vue.global.js")));

        String securityConfig = read("src/main/java/com/example/cinema/config/SecurityConfig.java");
        assertFalse(securityConfig.contains("unsafe-eval"));
        assertTrue(read("package.json").contains("\"build:check\""));
        assertTrue(read("package.json").contains("\"lint\""));
        assertTrue(read("package.json").contains("node --test"));
    }

    @Test
    @DisplayName("付款失敗重試應沿用同一訂單，且規則文字應與後端一致")
    void shouldRetryFailedPaymentOnSameOrder() throws IOException {
        String appPagesJs = read("frontend/src/modules/app-pages.js");

        assertTrue(appPagesJs.contains("activeOrderId: null"));
        assertTrue(appPagesJs.contains("let orderId = this.activeOrderId;"));
        assertTrue(appPagesJs.contains("if (!orderId) {"));
        assertTrue(appPagesJs.contains("checkout-order:${this.$route.params.movieId}:${this.$route.params.showtimeId}"));
        assertTrue(appPagesJs.contains("order.status === 'PENDING' || order.status === 'FAILED'"));
        assertTrue(appPagesJs.contains("new URLSearchParams(window.location.search).get('orderId')"));
        assertTrue(appPagesJs.contains("繼續付款"));
        assertTrue(appPagesJs.contains("同一會員於同一場次累計最多 4 張"));
        assertFalse(appPagesJs.contains("6 小時內最多 4 張"));
        assertFalse(appPagesJs.contains("只能同一個影廳"));
    }

    @Test
    @DisplayName("訂單詳情應允許取消後端支援的所有有效狀態")
    void shouldExposeAllServerSupportedCancellationStates() throws IOException {
        String appPagesJs = read("frontend/src/modules/app-pages.js");
        assertTrue(appPagesJs.contains("['PENDING', 'FAILED', 'PAID'].includes(order.status)"));
    }

    @Test
    @DisplayName("帳號入口應位於正常版面流，手機座位圖應在容器內捲動")
    void shouldKeepAccountBarAndSeatMapResponsive() throws IOException {
        String sharedJs = read("frontend/src/modules/spa-shared.js");
        String appPagesJs = read("frontend/src/modules/app-pages.js");
        String css = read("src/main/resources/static/css/styles.css");

        assertTrue(sharedJs.contains("<header class=\"site-utility-bar\">"));
        assertTrue(sharedJs.contains("<nav class=\"floating-buttons\" aria-label=\"帳號與後台入口\">"));
        assertTrue(appPagesJs.contains("class=\"seat-map-scroll\" role=\"region\""));
        assertTrue(css.contains(".site-utility-bar {"));
        assertTrue(css.contains(".seat-map-scroll {"));
        assertTrue(css.contains("overflow-x: auto;"));
        assertTrue(css.contains("grid-template-columns: minmax(0, 1fr);"));
    }

    @Test
    @DisplayName("Thymeleaf 頁面應共用 head 元件且不得保留行內樣式")
    void shouldUseSharedThymeleafHeadWithoutInlineStyles() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/resources/templates"))) {
            List<Path> templates = files
                    .filter(path -> path.toString().endsWith(".html"))
                    .filter(path -> !path.toString().contains("/fragments/"))
                    .toList();
            for (Path template : templates) {
                String html = Files.readString(template, StandardCharsets.UTF_8);
                assertTrue(html.contains("fragments/layout :: head"), "shared head missing: " + template);
                assertFalse(html.contains("<style>"), "inline style block should not exist: " + template);
                assertFalse(html.matches("(?s).*\\sstyle=\\\".*"), "inline style attribute should not exist: " + template);
            }
        }

        String memberFragment = read("src/main/resources/templates/fragments/member.html");
        assertTrue(memberFragment.contains("th:fragment=\"navigation(activePath, unreadCount)\""));
        assertTrue(memberFragment.contains("member-nav-badge"));
        assertTrue(memberFragment.contains("th:fragment=\"flash\""));
    }

    @Test
    @DisplayName("座位按鈕與輪播應提供完整鍵盤及讀屏狀態")
    void shouldExposeAccessibleSeatAndCarouselControls() throws IOException {
        String appPagesJs = read("frontend/src/modules/app-pages.js");
        String sharedJs = read("frontend/src/modules/spa-shared.js");

        assertTrue(appPagesJs.contains(":disabled=\"seat.reserved\""));
        assertTrue(appPagesJs.contains(":aria-label=\"seatAriaLabel(seat)\""));
        assertTrue(appPagesJs.contains(":aria-pressed=\"seat.reserved ? null"));
        assertTrue(appPagesJs.contains("已售出"));
        assertTrue(appPagesJs.contains("已選取"));

        assertTrue(sharedJs.contains("class=\"hero-autoplay-toggle\""));
        assertTrue(sharedJs.contains("(prefers-reduced-motion: reduce)"));
        assertTrue(sharedJs.contains("@focusin=\"onFocusIn\""));
        assertTrue(sharedJs.contains("@focusout=\"onFocusOut\""));
        assertTrue(sharedJs.contains(":tabindex=\"index === activeIndex ? 0 : -1\""));
    }

    @Test
    @DisplayName("Hero 應保留下一區首屏提示並提高標語對比")
    void shouldKeepHeroCompactAndReadable() throws IOException {
        String css = read("src/main/resources/static/css/styles.css");

        assertTrue(css.contains("--hero-carousel-height: clamp(300px, 31vw, 380px);"));
        assertTrue(css.contains("--hero-carousel-height: 240px;"));
        assertTrue(css.contains("--hero-tagline-color: #d0dcf7;"));
        assertTrue(css.contains(".hero-carousel-controls"));
        assertFalse(css.contains("radial-gradient(circle at 20% 30%"));
    }

    @Test
    @DisplayName("所有 Thymeleaf 頁面都應透過共用 head 宣告行動裝置 viewport")
    void shouldDeclareViewportThroughSharedHead() throws IOException {
        String sharedHead = read("src/main/resources/templates/fragments/layout.html");
        assertTrue(sharedHead.contains("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">"));

        try (Stream<Path> files = Files.walk(Path.of("src/main/resources/templates"))) {
            List<Path> templates = files
                    .filter(path -> path.toString().endsWith(".html"))
                    .filter(path -> !path.toString().contains("/fragments/"))
                    .toList();
            assertFalse(templates.isEmpty());
            for (Path template : templates) {
                assertTrue(
                        Files.readString(template, StandardCharsets.UTF_8)
                                .contains("fragments/layout :: head"),
                        "shared viewport head missing: " + template);
            }
        }
    }

    @Test
    @DisplayName("測試付款模式應由後端能力開關控制")
    void shouldHidePaymentSimulationWhenModeOverrideIsDisabled() throws IOException {
        String appPagesJs = read("frontend/src/modules/app-pages.js");

        assertTrue(appPagesJs.contains("paymentModeOverrideEnabled: false"));
        assertTrue(appPagesJs.contains("v-else-if=\"paymentModeOverrideEnabled\""));
        assertTrue(appPagesJs.contains("/member/api/orders/payment-options"));
        assertTrue(appPagesJs.contains("const modeQuery = this.paymentModeOverrideEnabled"));
    }

    @Test
    @DisplayName("電影海報與輪播應使用受控大小的 WebP 素材")
    void shouldUseOptimizedWebpMovieAssets() throws IOException {
        Path imageDirectory = Path.of("src/main/resources/static/images");
        List<Path> webpFiles;
        List<Path> pngFiles;
        try (Stream<Path> files = Files.list(imageDirectory)) {
            List<Path> images = files.filter(Files::isRegularFile).toList();
            webpFiles = images.stream().filter(path -> path.toString().endsWith(".webp")).toList();
            pngFiles = images.stream().filter(path -> path.toString().endsWith(".png")).toList();
        }

        assertEquals(20, webpFiles.size());
        assertEquals(10, webpFiles.stream().filter(path -> path.getFileName().toString().endsWith("-poster.webp")).count());
        assertEquals(10, webpFiles.stream().filter(path -> path.getFileName().toString().endsWith("-carousel.webp")).count());
        assertTrue(pngFiles.isEmpty(), "被 WebP 取代的 PNG 不應繼續留在正式靜態資源中");

        String movieService = read("src/main/java/com/example/cinema/service/MovieService.java");
        String assetMigration = read("src/main/resources/db/migration/R__movie_catalog_assets.sql");
        long totalBytes = 0;
        for (Path asset : webpFiles) {
            String publicPath = "/images/" + asset.getFileName();
            long bytes = Files.size(asset);
            totalBytes += bytes;
            assertTrue(bytes <= 320L * 1024L, "單張圖片過大: " + asset);
            assertTrue(movieService.contains(publicPath), "MovieService 缺少圖片引用: " + publicPath);
            assertTrue(assetMigration.contains(publicPath), "Flyway 素材表缺少圖片引用: " + publicPath);
        }
        assertTrue(totalBytes <= 4L * 1024L * 1024L, "電影圖片總量不得超過 4 MiB");
        assertFalse(movieService.contains(".png"));
        assertFalse(assetMigration.contains(".png"));
    }

    private static String read(String relativePath) throws IOException {
        return Files.readString(Path.of(relativePath), StandardCharsets.UTF_8);
    }

    private static int countOccurrences(String source, String target) {
        int count = 0;
        int index = 0;
        while (true) {
            index = source.indexOf(target, index);
            if (index < 0) {
                return count;
            }
            count++;
            index += target.length();
        }
    }
}
