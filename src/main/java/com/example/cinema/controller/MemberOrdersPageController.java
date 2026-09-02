package com.example.cinema.controller;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.cinema.config.AppClock;
import com.example.cinema.dto.OrderDetailResponse;
import com.example.cinema.dto.OrderSummaryResponse;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.Movie;
import com.example.cinema.model.OrderStatus;
import com.example.cinema.model.Showtime;
import com.example.cinema.service.MemberOrderQueryService;
import com.example.cinema.service.MemberOrderService;
import com.example.cinema.service.MovieService;
import com.example.cinema.service.OrderPolicy;

import org.springframework.beans.factory.annotation.Value;

@Controller
public class MemberOrdersPageController {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter SHOW_TS = DateTimeFormatter.ofPattern("MM/dd HH:mm");

    private final MemberOrderService memberOrderService;
    private final MemberOrderQueryService memberOrderQueryService;
    private final MovieService movieService;
    private final OrderPolicy orderPolicy;
    private final int notificationRetentionDays;

    public MemberOrdersPageController(
            MemberOrderService memberOrderService,
            MemberOrderQueryService memberOrderQueryService,
            MovieService movieService,
            OrderPolicy orderPolicy,
            @Value("${app.notification.retention-days:30}") int notificationRetentionDays) {
        this.memberOrderService = memberOrderService;
        this.memberOrderQueryService = memberOrderQueryService;
        this.movieService = movieService;
        this.orderPolicy = orderPolicy;
        this.notificationRetentionDays = Math.max(1, notificationRetentionDays);
    }

    @GetMapping("/member/orders")
    public String list(Authentication authentication, Model model) {
        String username = authentication == null ? null : authentication.getName();
        List<MemberOrderSummaryVm> pendingOrFailedOrders = new ArrayList<>();
        List<MemberOrderSummaryVm> activePaidOrders = new ArrayList<>();
        List<MemberOrderSummaryVm> historyPaidOrders = new ArrayList<>();
        List<MemberOrderSummaryVm> inactiveOrders = new ArrayList<>();

        try {
            List<OrderSummaryResponse> raw = memberOrderQueryService.listAllOrders(username, 300);
            Instant now = AppClock.nowInstant();
            Map<String, Movie> movieSnapshot = loadMovieSnapshot(raw);
            Map<String, Integer> durationByShowtime = resolveShowtimeDurations(raw, movieSnapshot);

            for (OrderSummaryResponse order : raw) {
                MemberOrderSummaryVm vm = toVm(order, movieSnapshot);
                String status = normalizeStatus(order.status());
                if ("PENDING".equals(status) || "FAILED".equals(status)) {
                    pendingOrFailedOrders.add(vm);
                    continue;
                }
                if ("PAID".equals(status)) {
                    if (isUpcomingOrInProgress(order, now, durationByShowtime)) {
                        activePaidOrders.add(vm);
                    } else {
                        historyPaidOrders.add(vm);
                    }
                    continue;
                }
                inactiveOrders.add(vm);
            }
        } catch (Exception ex) {
            pendingOrFailedOrders = Collections.emptyList();
            activePaidOrders = Collections.emptyList();
            historyPaidOrders = Collections.emptyList();
            inactiveOrders = Collections.emptyList();
            model.addAttribute("error", "無法載入訂單（資料庫可能尚未啟動）。");
        }
        model.addAttribute("pendingOrFailedOrders", pendingOrFailedOrders);
        model.addAttribute("activePaidOrders", activePaidOrders);
        model.addAttribute("historyPaidOrders", historyPaidOrders);
        model.addAttribute("inactiveOrders", inactiveOrders);
        model.addAttribute("notificationRetentionDays", notificationRetentionDays);
        return "member-orders";
    }

    @GetMapping("/member/orders/{orderId}")
    public String detail(Authentication authentication, @PathVariable long orderId, Model model,
            RedirectAttributes redirectAttributes) {
        String username = authentication == null ? null : authentication.getName();
        try {
            OrderDetailResponse raw = memberOrderQueryService.getOrder(username, orderId);
            Map<String, Movie> movieSnapshot = movieService.getMovieCatalogSnapshot(
                    raw.movieId() == null ? List.of() : List.of(raw.movieId()));
            model.addAttribute("order", toDetailVm(raw, movieSnapshot));
            return "member-order-detail";
        } catch (Exception ex) {
            redirectAttributes.addFlashAttribute("error", "找不到此訂單或無權限查看。");
            return "redirect:/member/orders";
        }
    }

    @PostMapping("/member/orders/{orderId}/cancel")
    public String cancel(Authentication authentication, @PathVariable long orderId,
            RedirectAttributes redirectAttributes) {
        String username = authentication == null ? null : authentication.getName();
        try {
            memberOrderService.cancelOrder(username, orderId);
            redirectAttributes.addFlashAttribute("success", "已取消訂單 #" + orderId);
        } catch (TicketPurchaseRuleViolationException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
        } catch (Exception ex) {
            redirectAttributes.addFlashAttribute("error", "取消失敗（系統忙碌或訂單不存在）。");
        }
        return "redirect:/member/orders";
    }

    private MemberOrderSummaryVm toVm(OrderSummaryResponse o, Map<String, Movie> movieSnapshot) {
        String movieTitle = movieTitle(o.movieId(), movieSnapshot);
        String showtime = showtimeStart(o.movieId(), o.showtimeId(), o.showStartAt(), movieSnapshot);
        OrderPolicy.CancellationDecision cancelPolicy = orderPolicy.evaluateCancellation(
                OrderStatus.fromDb(o.status()),
                o.showStartAt());
        String normalizedStatus = normalizeStatus(o.status());
        String pendingRemainLabel = buildPendingRemainLabel(normalizedStatus, o.createdAt());
        boolean payable = isPayable(normalizedStatus, o.createdAt());
        return new MemberOrderSummaryVm(
                o.orderId(),
                o.movieId(),
                o.showtimeId(),
                movieTitle,
                showtime,
                o.auditorium(),
                o.totalQty(),
                o.totalPrice(),
                normalizedStatus,
                statusLabel(normalizedStatus),
                fmt(o.createdAt()),
                fmt(o.paidAt()),
                cancelPolicy.allowed(),
                cancelPolicy.reason(),
                pendingRemainLabel,
                payable);
    }

    private MemberOrderDetailVm toDetailVm(OrderDetailResponse o, Map<String, Movie> movieSnapshot) {
        String movieTitle = movieTitle(o.movieId(), movieSnapshot);
        String showtime = showtimeStart(o.movieId(), o.showtimeId(), o.showStartAt(), movieSnapshot);
        String normalizedStatus = normalizeStatus(o.status());
        OrderPolicy.CancellationDecision cancelPolicy = orderPolicy.evaluateCancellation(
                OrderStatus.fromDb(normalizedStatus),
                o.showStartAt());
        return new MemberOrderDetailVm(
                o.orderId(),
                o.movieId(),
                o.showtimeId(),
                movieTitle,
                showtime,
                o.auditorium(),
                o.totalQty(),
                o.unitPrice(),
                o.totalPrice(),
                o.status(),
                statusLabel(normalizeStatus(o.status())),
                fmt(o.createdAt()),
                fmt(o.paidAt()),
                fmt(o.cancelledAt()),
                fmt(o.failedAt()),
                fmt(o.expiredAt()),
                o.failureReason(),
                o.paymentAttempts(),
                o.seatIds(),
                cancelPolicy.allowed(),
                cancelPolicy.reason(),
                isPayable(normalizedStatus, o.createdAt()));
    }

    private boolean isUpcomingOrInProgress(OrderSummaryResponse order, Instant now, Map<String, Integer> durationByShowtime) {
        if (order == null || order.showStartAt() == null) {
            return false;
        }
        String key = showtimeKey(order.movieId(), order.showtimeId());
        int durationMinutes = Math.max(0, durationByShowtime.getOrDefault(key, 0));
        Instant showEnd = order.showStartAt().plus(durationMinutes, ChronoUnit.MINUTES);
        return showEnd.isAfter(now);
    }

    private Map<String, Integer> resolveShowtimeDurations(
            List<OrderSummaryResponse> orders,
            Map<String, Movie> movieSnapshot) {
        Map<String, Integer> map = new HashMap<>();
        if (orders == null || orders.isEmpty()) {
            return map;
        }
        for (OrderSummaryResponse order : orders) {
            if (order == null) {
                continue;
            }
            String key = showtimeKey(order.movieId(), order.showtimeId());
            if (map.containsKey(key)) {
                continue;
            }
            int duration = findShowtime(movieSnapshot, order.movieId(), order.showtimeId())
                    .map(showtime -> Math.max(0, showtime.getDurationMinutes()))
                    .orElse(0);
            map.put(key, duration);
        }
        return map;
    }

    private static String showtimeKey(String movieId, String showtimeId) {
        return String.valueOf(movieId) + "|" + String.valueOf(showtimeId);
    }

    private String buildPendingRemainLabel(String status, Instant createdAt) {
        if (!("PENDING".equals(status) || "FAILED".equals(status)) || createdAt == null) {
            if ("FAILED".equals(status) && createdAt == null) {
                return "付款失敗，可重新付款或取消訂單。";
            }
            return null;
        }
        Instant deadline = createdAt.plus(orderPolicy.pendingTimeoutMinutes(), ChronoUnit.MINUTES);
        Instant now = AppClock.nowInstant();
        if (!now.isBefore(deadline)) {
            return "超過付款時限，系統將於 1 分鐘內自動轉為失效。";
        }
        if ("FAILED".equals(status)) {
            return "付款失敗，可在付款時限內重新付款或取消訂單。";
        }
        long remainingSeconds = ChronoUnit.SECONDS.between(now, deadline);
        long remainingMinutes = Math.max(1, (remainingSeconds + 59) / 60);
        return "待付款，剩餘約 " + remainingMinutes + " 分鐘。";
    }

    private boolean isPayable(String status, Instant createdAt) {
        return ("PENDING".equals(status) || "FAILED".equals(status))
                && !orderPolicy.isPastPendingTimeout(createdAt);
    }

    private static String normalizeStatus(String status) {
        return status == null ? "UNKNOWN" : status.trim().toUpperCase();
    }

    private static String statusLabel(String normalizedStatus) {
        return switch (normalizedStatus) {
            case "PENDING" -> "待付款";
            case "PAID" -> "已付款";
            case "FAILED" -> "付款失敗";
            case "EXPIRED" -> "已失效";
            case "CANCELLED" -> "已取消";
            default -> normalizedStatus;
        };
    }

    private Map<String, Movie> loadMovieSnapshot(List<OrderSummaryResponse> orders) {
        if (orders == null || orders.isEmpty()) {
            return Map.of();
        }
        return movieService.getMovieCatalogSnapshot(orders.stream()
                .filter(java.util.Objects::nonNull)
                .map(OrderSummaryResponse::movieId)
                .toList());
    }

    private static String movieTitle(String movieId, Map<String, Movie> movieSnapshot) {
        if (movieId == null) {
            return "";
        }
        Movie movie = movieSnapshot.get(movieId);
        return movie == null ? movieId : movie.getTitle();
    }

    private String showtimeStart(
            String movieId,
            String showtimeId,
            Instant showStartAt,
            Map<String, Movie> movieSnapshot) {
        if (showStartAt != null) {
            return AppClock.format(showStartAt, SHOW_TS);
        }
        if (movieId == null || showtimeId == null) {
            return "";
        }
        Optional<Showtime> showtime = findShowtime(movieSnapshot, movieId, showtimeId);
        try {
            Instant resolved = showtime.map(movieService::resolveShowStartInstant).orElse(null);
            if (resolved == null) {
                return showtimeId;
            }
            return AppClock.format(resolved, SHOW_TS);
        } catch (Exception ex) {
            return showtime.map(Showtime::getStartTime).orElse(showtimeId);
        }
    }

    private static Optional<Showtime> findShowtime(
            Map<String, Movie> movieSnapshot,
            String movieId,
            String showtimeId) {
        if (movieId == null || showtimeId == null) {
            return Optional.empty();
        }
        Movie movie = movieSnapshot.get(movieId);
        if (movie == null) {
            return Optional.empty();
        }
        return movie.getShowtimes().stream()
                .filter(showtime -> showtimeId.equals(showtime.getId()))
                .findFirst();
    }

    private static String fmt(Instant value) {
        return value == null ? "" : AppClock.format(value, TS);
    }

    public record MemberOrderSummaryVm(
            long orderId,
            String movieId,
            String showtimeId,
            String movieTitle,
            String showtimeStartTime,
            String auditorium,
            int totalQty,
            int totalPrice,
            String status,
            String statusLabel,
            String createdAt,
            String paidAt,
            boolean cancellable,
            String cancelHint,
            String pendingRemainLabel,
            boolean payable) {
    }

    public record MemberOrderDetailVm(
            long orderId,
            String movieId,
            String showtimeId,
            String movieTitle,
            String showtimeStartTime,
            String auditorium,
            int totalQty,
            int unitPrice,
            int totalPrice,
            String status,
            String statusLabel,
            String createdAt,
            String paidAt,
            String cancelledAt,
            String failedAt,
            String expiredAt,
            String failureReason,
            int paymentAttempts,
            List<String> seatIds,
            boolean cancellable,
            String cancelHint,
            boolean payable) {
    }
}
