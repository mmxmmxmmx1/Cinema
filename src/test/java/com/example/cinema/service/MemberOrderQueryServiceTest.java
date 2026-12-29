package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.cinema.dao.MemberOrderDao;
import com.example.cinema.dao.MemberOrderDao.OrderSummaryRow;
import com.example.cinema.dao.OrderReservationDao;
import com.example.cinema.dao.OrderReservationDao.UpcomingBookingRow;
import com.example.cinema.dao.UserDao;
import com.example.cinema.dto.OrderSummaryResponse;
import com.example.cinema.dto.UpcomingBookingResponse;
import com.example.cinema.model.Movie;
import com.example.cinema.model.OrderStatus;
import com.example.cinema.model.Showtime;
import com.example.cinema.model.User;
import com.example.cinema.model.User.UserType;

@ExtendWith(MockitoExtension.class)
@DisplayName("會員訂單查詢服務")
class MemberOrderQueryServiceTest {

    @Mock
    private UserDao userDao;

    @Mock
    private MemberOrderDao orderDao;

    @Mock
    private OrderReservationDao reservationDao;

    @Mock
    private MovieService movieService;

    @Mock
    private OrderScreeningResolver screeningResolver;

    private MemberOrderQueryService service;

    @BeforeEach
    void setUp() {
        service = new MemberOrderQueryService(
                userDao,
                orderDao,
                reservationDao,
                movieService,
                screeningResolver);
        when(userDao.findMemberByUsername("member01")).thenReturn(Optional.of(member()));
    }

    @Test
    @DisplayName("即將到來訂票應批次取得電影標題")
    void shouldBatchMovieLookupForUpcomingBookings() {
        Instant future = Instant.now().plusSeconds(7200);
        List<UpcomingBookingRow> rows = List.of(
                new UpcomingBookingRow(1L, "mv-01", "mv-01-st1", "1號廳", 1, LocalDate.now(), future),
                new UpcomingBookingRow(2L, "mv-02", "mv-02-st1", "2號廳", 2, LocalDate.now(), future));
        when(reservationDao.findUpcomingBookings(eq(7L), any(Instant.class), any(LocalDate.class), eq(5)))
                .thenReturn(rows);
        when(movieService.getMovieCatalogSnapshot(anyCollection())).thenReturn(Map.of(
                "mv-01", movie("mv-01", "電影一", "mv-01-st1"),
                "mv-02", movie("mv-02", "電影二", "mv-02-st1")));
        when(screeningResolver.resolve(anyString(), anyString(), any(LocalDate.class), any(Instant.class)))
                .thenAnswer(invocation -> invocation.getArgument(3, Instant.class));

        List<UpcomingBookingResponse> result = service.listUpcomingBookings("member01", 5);

        assertEquals(List.of("電影一", "電影二"), result.stream().map(UpcomingBookingResponse::movieTitle).toList());
        verify(movieService).getMovieCatalogSnapshot(anyCollection());
        verify(movieService, never()).getMovieWithAvailability(anyString());
    }

    @Test
    @DisplayName("有效訂單片長應使用建立訂單時的快照")
    void shouldBatchShowtimeDurationLookupForActiveOrders() {
        Instant future = Instant.now().plusSeconds(3600);
        OrderSummaryRow row = new OrderSummaryRow(
                3L,
                "mv-01",
                "mv-01-st1",
                "1號廳",
                1,
                300,
                OrderStatus.PAID,
                Instant.now().minusSeconds(60),
                Instant.now(),
                LocalDate.now(),
                future,
                120);
        when(orderDao.findPaidSummariesByMemberAndWindow(
                eq(7L), any(Instant.class), eq(true), eq(5))).thenReturn(List.of(row));
        when(screeningResolver.resolveWithCurrentFallback(
                eq("mv-01"), eq("mv-01-st1"), any(LocalDate.class), eq(future)))
                .thenReturn(future);
        List<OrderSummaryResponse> result = service.listActiveOrders("member01", 5);

        assertEquals(1, result.size());
        assertEquals(120, result.get(0).durationMinutes());
        verify(movieService, never()).getMovieCatalogSnapshot(anyCollection());
        verify(movieService, never()).getShowtime(anyString(), anyString());
    }

    private static User member() {
        return new User(
                7L,
                "member01",
                "",
                "",
                "member@example.com",
                "",
                "unused",
                UserType.MEMBER,
                LocalDateTime.now(),
                List.of());
    }

    private static Movie movie(String id, String title, String showtimeId) {
        return new Movie(
                id,
                title,
                "",
                "",
                "",
                List.of(new Showtime(showtimeId, "12:00", 120, "1號廳")));
    }
}
