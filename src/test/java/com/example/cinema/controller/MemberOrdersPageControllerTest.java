package com.example.cinema.controller;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.example.cinema.config.AppClock;
import com.example.cinema.dto.OrderSummaryResponse;
import com.example.cinema.dto.OrderDetailResponse;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.Movie;
import com.example.cinema.model.Showtime;
import com.example.cinema.service.MemberOrderQueryService;
import com.example.cinema.service.MemberOrderService;
import com.example.cinema.service.MovieService;
import com.example.cinema.service.OrderPolicy;

@WebMvcTest(MemberOrdersPageController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(OrderPolicy.class)
@DisplayName("會員訂單頁面控制器")
class MemberOrdersPageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemberOrderService memberOrderService;

    @MockitoBean
    private MemberOrderQueryService memberOrderQueryService;

    @MockitoBean
    private MovieService movieService;

    @AfterEach
    void restoreDefaultZone() {
        new AppClock("Asia/Taipei");
    }

    @Test
    @DisplayName("取消訂單違規時應顯示錯誤訊息")
    void shouldShowErrorWhenCancelRejected() throws Exception {
        doThrow(new TicketPurchaseRuleViolationException("開演前 30 分鐘內與開演後不可取消訂單。"))
                .when(memberOrderService).cancelOrder(nullable(String.class), anyLong());

        mockMvc.perform(post("/member/orders/100/cancel").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/orders"))
                .andExpect(flash().attribute("error", "開演前 30 分鐘內與開演後不可取消訂單。"));
    }

    @Test
    @DisplayName("取消訂單成功時應顯示成功訊息")
    void shouldShowSuccessWhenCancelAccepted() throws Exception {
        mockMvc.perform(post("/member/orders/101/cancel").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(view().name("redirect:/member/orders"))
                .andExpect(flash().attributeExists("success"));

        verify(memberOrderService).cancelOrder(nullable(String.class), anyLong());
    }

    @Test
    @DisplayName("列表應以 MM/dd HH:mm 統一顯示場次時間")
    void shouldRenderConsistentShowtimeLabelFromOrderInstant() throws Exception {
        Instant showStart = ZonedDateTime.of(2026, 2, 12, 8, 50, 0, 0,
                ZoneId.of("Asia/Taipei")).toInstant();
        when(memberOrderQueryService.listAllOrders(nullable(String.class), anyInt())).thenReturn(List.of(
                new OrderSummaryResponse(1L, "mv-02", "mv-02-st1", "1號廳", 4, 1200, "PAID",
                        Instant.parse("2026-02-12T00:00:00Z"), Instant.parse("2026-02-12T00:05:00Z"), showStart)));
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(movieSnapshot());

        mockMvc.perform(get("/member/orders").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("member-orders"))
                .andExpect(model().attributeExists("activePaidOrders"))
                .andExpect(model().attributeDoesNotExist("notificationRetentionDays"))
                .andExpect(content().string(not(containsString("通知訊息只保留"))))
                .andExpect(content().string(not(containsString("站內通知只保留"))))
                .andExpect(content().string(containsString("02/12 08:50")));
    }

    @Test
    @DisplayName("頁面時間應採用目前 AppClock 時區而非類別載入時的時區")
    void shouldRenderUsingCurrentAppClockZone() throws Exception {
        new AppClock("UTC");
        Instant showStart = Instant.parse("2026-02-12T00:50:00Z");
        when(memberOrderQueryService.listAllOrders(nullable(String.class), anyInt())).thenReturn(List.of(
                new OrderSummaryResponse(2L, "mv-02", "mv-02-st1", "1號廳", 1, 300, "PAID",
                        Instant.parse("2026-02-12T00:00:00Z"),
                        Instant.parse("2026-02-12T00:05:00Z"),
                        showStart)));
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(movieSnapshot());

        mockMvc.perform(get("/member/orders"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("02/12 00:50")));
    }

    @Test
    @DisplayName("待付款訂單應提供返回原訂單的繼續付款連結")
    void shouldRenderRetryPaymentLinkForPendingOrder() throws Exception {
        Instant now = Instant.now();
        when(memberOrderQueryService.listAllOrders(nullable(String.class), anyInt())).thenReturn(List.of(
                new OrderSummaryResponse(7L, "mv-02", "mv-02-st1", "1號廳", 1, 300, "PENDING",
                        now, null, now.plusSeconds(3600))));
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(movieSnapshot());

        mockMvc.perform(get("/member/orders").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("繼續付款")))
                .andExpect(content().string(containsString("/checkout/mv-02/showtimes/mv-02-st1?orderId=7")));
    }

    @Test
    @DisplayName("付款失敗訂單詳情也應提供返回原訂單的繼續付款連結")
    void shouldRenderRetryPaymentLinkOnFailedOrderDetail() throws Exception {
        Instant now = Instant.now();
        when(memberOrderQueryService.getOrder(nullable(String.class), anyLong())).thenReturn(
                new OrderDetailResponse(
                        8L, "mv-02", "mv-02-st1", "1號廳", 1, 300, 300, "FAILED",
                        now, null, now.plusSeconds(3600), null, now, null,
                        "PAYMENT_FAILED", 1, List.of("A01")));
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(movieSnapshot());

        mockMvc.perform(get("/member/orders/8").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("繼續付款")))
                .andExpect(content().string(containsString("/checkout/mv-02/showtimes/mv-02-st1?orderId=8")));
    }

    @Test
    @DisplayName("頁面取消提示應直接採用 OrderPolicy 的 30 分鐘規則")
    void shouldRenderCancellationReasonFromSharedOrderPolicy() throws Exception {
        Instant now = Instant.now();
        when(memberOrderQueryService.listAllOrders(nullable(String.class), anyInt())).thenReturn(List.of(
                new OrderSummaryResponse(9L, "mv-02", "mv-02-st1", "1號廳", 1, 300, "PAID",
                        now.minusSeconds(60), now, now.plusSeconds(20 * 60))));
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(movieSnapshot());

        mockMvc.perform(get("/member/orders"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("開演前 30 分鐘內與開演後不可取消訂單。")));
    }

    @Test
    @DisplayName("大量訂單應只載入一次電影目錄快照")
    void shouldLoadMovieCatalogOnlyOnceForLargeOrderList() throws Exception {
        Instant now = Instant.now();
        List<OrderSummaryResponse> orders = IntStream.range(0, 300)
                .mapToObj(index -> new OrderSummaryResponse(
                        index + 1L,
                        "mv-02",
                        "mv-02-st1",
                        "1號廳",
                        1,
                        300,
                        "PENDING",
                        now,
                        null,
                        now.plusSeconds(3600)))
                .toList();
        when(memberOrderQueryService.listAllOrders(nullable(String.class), anyInt())).thenReturn(orders);
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(movieSnapshot());

        mockMvc.perform(get("/member/orders").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("member-orders"));

        verify(movieService, times(1)).getMovieCatalogSnapshot(anyCollection());
        verify(movieService, never()).getMovieWithAvailability(anyString());
        verify(movieService, never()).getShowtime(anyString(), anyString());
    }

    private static Map<String, Movie> movieSnapshot() {
        return Map.of(
                "mv-02",
                new Movie(
                        "mv-02",
                        "貓本海默",
                        "",
                        "",
                        "",
                        List.of(new Showtime("mv-02-st1", "08:50", 180, "1號廳"))));
    }
}
