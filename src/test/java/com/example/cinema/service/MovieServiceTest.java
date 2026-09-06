package com.example.cinema.service;

import com.example.cinema.model.Movie;
import com.example.cinema.model.SeatLayout;
import com.example.cinema.model.Showtime;
import com.example.cinema.model.ShowtimeDetails;
import com.example.cinema.exception.ServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * MovieService 測試單元
 * 測試電影服務的核心功能
 */
@DisplayName("電影服務測試")
class MovieServiceTest {

    private static final ZoneId LOCAL_ZONE = ZoneId.of("Asia/Taipei");
    private static final LocalTime OPERATIONAL_DAY_START = LocalTime.of(5, 0);

    private MovieService movieService;

    @BeforeEach
    void setUp() {
        movieService = new MovieService();
        movieService.setFallbackEnabled(true);
    }

    @Test
    @DisplayName("應該返回所有電影列表")
    void shouldReturnAllMovies() {
        // When
        List<Movie> movies = movieService.getMovies();

        // Then
        assertNotNull(movies, "電影列表不應為 null");
        assertFalse(movies.isEmpty(), "電影列表不應為空");
        assertEquals(10, movies.size(), "應該有 10 部電影");
    }

    @Test
    @DisplayName("內建三廳時刻表不得有時間重疊")
    void fallbackScheduleShouldNotOverlapWithinAuditorium() {
        record ScheduledShowtime(String movieId, Showtime showtime) {
        }
        List<ScheduledShowtime> schedule = movieService.getMovies().stream()
                .flatMap(movie -> movie.getShowtimes().stream()
                        .map(showtime -> new ScheduledShowtime(movie.getId(), showtime)))
                .toList();

        for (int i = 0; i < schedule.size(); i++) {
            for (int j = i + 1; j < schedule.size(); j++) {
                ScheduledShowtime first = schedule.get(i);
                ScheduledShowtime second = schedule.get(j);
                if (!first.showtime().getAuditorium().equals(second.showtime().getAuditorium())) {
                    continue;
                }
                int firstStart = MovieService.operationalMinute(LocalTime.parse(first.showtime().getStartTime()));
                int secondStart = MovieService.operationalMinute(LocalTime.parse(second.showtime().getStartTime()));
                boolean overlap = firstStart < secondStart + second.showtime().getDurationMinutes()
                        && secondStart < firstStart + first.showtime().getDurationMinutes();
                assertFalse(
                        overlap,
                        first.movieId() + "/" + first.showtime().getId() + " 與 "
                                + second.movieId() + "/" + second.showtime().getId() + " 不得重疊");
            }
        }
    }

    @Test
    @DisplayName("管理識別碼不得包含路徑分隔符或超過資料庫欄位長度")
    void shouldRejectUnsafeResourceIds() {
        assertThrows(
                IllegalArgumentException.class,
                () -> movieService.saveShowtimeOverride(
                        "mv/01", "showtime", "10:00", 120, "1號廳", "admin"));
        assertThrows(
                IllegalArgumentException.class,
                () -> movieService.saveShowtimeOverride(
                        "mv-01", "x".repeat(51), "10:00", 120, "1號廳", "admin"));
    }

    @Test
    @DisplayName("應該根據 ID 返回特定電影")
    void shouldReturnMovieById() {
        // Given
        String movieId = "mv-01";

        // When
        Optional<Movie> movie = movieService.getMovieWithAvailability(movieId);

        // Then
        assertTrue(movie.isPresent(), "應該找到電影");
        assertEquals(movieId, movie.get().getId(), "電影 ID 應該匹配");
        assertEquals("貓砂:第二部", movie.get().getTitle(), "電影標題應該匹配");
    }

    @Test
    @DisplayName("電影目錄快照應批次回傳指定電影且不可修改")
    void shouldReturnImmutableMovieCatalogSnapshot() {
        Map<String, Movie> snapshot = movieService.getMovieCatalogSnapshot(
                List.of("mv-01", "mv-02", "mv-01", "mv-999"));

        assertEquals(2, snapshot.size());
        assertEquals("貓砂:第二部", snapshot.get("mv-01").getTitle());
        assertEquals("貓本海默", snapshot.get("mv-02").getTitle());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.put("mv-03", snapshot.get("mv-01")));
    }

    @Test
    @DisplayName("當電影 ID 不存在時應該返回空")
    void shouldReturnEmptyWhenMovieNotFound() {
        // Given
        String invalidMovieId = "mv-999";

        // When
        Optional<Movie> movie = movieService.getMovieWithAvailability(invalidMovieId);

        // Then
        assertFalse(movie.isPresent(), "不存在的電影應該返回空");
    }

    @Test
    @DisplayName("應該返回電影的場次信息")
    void shouldReturnShowtimeForMovie() {
        // Given
        String movieId = "mv-01";
        String showtimeId = "mv-01-st1";

        // When
        Optional<Showtime> showtime = movieService.getShowtime(movieId, showtimeId);

        // Then
        assertTrue(showtime.isPresent(), "應該找到場次");
        assertEquals(showtimeId, showtime.get().getId(), "場次 ID 應該匹配");
        assertEquals("20:10", showtime.get().getStartTime(), "場次時間應該匹配");
    }

    @Test
    @DisplayName("當場次 ID 不存在時應該返回空")
    void shouldReturnEmptyWhenShowtimeNotFound() {
        // Given
        String movieId = "mv-01";
        String invalidShowtimeId = "mv-01-st999";

        // When
        Optional<Showtime> showtime = movieService.getShowtime(movieId, invalidShowtimeId);

        // Then
        assertFalse(showtime.isPresent(), "不存在的場次應該返回空");
    }

    @Test
    @DisplayName("應該返回座位佈局")
    void shouldReturnSeatLayout() {
        // Given
        String movieId = "mv-01";
        String showtimeId = "mv-01-st1";

        // When
        SeatLayout seatLayout = movieService.getSeatLayout(movieId, showtimeId);

        // Then
        assertNotNull(seatLayout, "座位佈局不應為 null");
        assertEquals(12, seatLayout.getRows(), "應該有 12 排");
        assertEquals(8, seatLayout.getColumns(), "應該有 8 列");
        assertEquals(96, seatLayout.getSeats().size(), "應該有 96 個座位");
    }

    @Test
    @DisplayName("應該返回場次詳細信息包含座位佈局")
    void shouldReturnShowtimeDetails() {
        // Given
        String movieId = "mv-01";
        String showtimeId = "mv-01-st1";

        // When
        ShowtimeDetails details = movieService.getShowtimeDetails(movieId, showtimeId);

        // Then
        assertNotNull(details, "場次詳情不應為 null");
        assertNotNull(details.getShowtime(), "場次信息不應為 null");
        assertNotNull(details.getSeatLayout(), "座位佈局不應為 null");
        assertEquals(showtimeId, details.getShowtime().getId(), "場次 ID 應該匹配");
    }

    @Test
    @DisplayName("當場次不存在時獲取座位佈局應該拋出異常")
    void shouldThrowExceptionWhenGettingSeatLayoutForInvalidShowtime() {
        // Given
        String movieId = "mv-01";
        String invalidShowtimeId = "mv-01-st999";

        // When & Then
        assertThrows(IllegalArgumentException.class, () -> {
            movieService.getSeatLayout(movieId, invalidShowtimeId);
        }, "應該拋出 IllegalArgumentException");
    }

    @Test
    @DisplayName("電影應該包含場次列表")
    void shouldReturnMovieWithShowtimes() {
        // Given
        String movieId = "mv-01";

        // When
        Optional<Movie> movie = movieService.getMovieWithAvailability(movieId);

        // Then
        assertTrue(movie.isPresent(), "應該找到電影");
        assertNotNull(movie.get().getShowtimes(), "場次列表不應為 null");
        assertFalse(movie.get().getShowtimes().isEmpty(), "場次列表不應為空");
    }

    @Test
    @DisplayName("前台場次資訊應該只回傳未過時段")
    void shouldReturnOnlyUpcomingShowtimesForCustomerView() {
        String movieId = "mv-02";

        Optional<Movie> movie = movieService.getMovieWithUpcomingShowtimes(movieId);

        assertTrue(movie.isPresent(), "應該找到電影");
        LocalTime now = LocalTime.now(LOCAL_ZONE);
        LocalTime effectiveNow = now.isBefore(OPERATIONAL_DAY_START) ? now.plusHours(24) : now;

        for (Showtime showtime : movie.get().getShowtimes()) {
            LocalTime start = LocalTime.parse(showtime.getStartTime());
            LocalTime normalized = start.isBefore(OPERATIONAL_DAY_START) ? start.plusHours(24) : start;
            assertTrue(normalized.isAfter(effectiveNow),
                    "回傳的場次都必須是未過時間，違規場次: " + showtime.getStartTime());
        }
    }

    @Test
    @DisplayName("訂票時段應為 07:00 到 22:45（不含 22:45）")
    void shouldRespectDailyBookingWindow() {
        assertFalse(movieService.isBookingWindowOpen(LocalTime.of(6, 59)));
        assertTrue(movieService.isBookingWindowOpen(LocalTime.of(7, 0)));
        assertTrue(movieService.isBookingWindowOpen(LocalTime.of(22, 44)));
        assertFalse(movieService.isBookingWindowOpen(LocalTime.of(22, 45)));
    }

    @Test
    @DisplayName("22:40 到 22:44 之間應出現停止訂票警告")
    void shouldEnableWarningBetween2240And2244() {
        assertFalse(movieService.isBookingWarning(LocalTime.of(22, 39)));
        assertTrue(movieService.isBookingWarning(LocalTime.of(22, 40)));
        assertTrue(movieService.isBookingWarning(LocalTime.of(22, 44)));
        assertFalse(movieService.isBookingWarning(LocalTime.of(22, 45)));
    }

    @Test
    @DisplayName("營運日排序應將凌晨場次排在晚間場次之後")
    void shouldSortAfterMidnightShowtimeAfterEveningShowtime() {
        assertTrue(
                MovieService.operationalMinute(LocalTime.of(1, 0))
                        > MovieService.operationalMinute(LocalTime.of(23, 0)));
    }

    @Test
    @DisplayName("資料庫可用但電影全停用時不應讓內建目錄復活")
    void shouldKeepCatalogEmptyWhenDatabaseQuerySucceedsWithNoEnabledMovies() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForList(anyString())).thenReturn(List.of());
        movieService.setJdbcTemplate(jdbcTemplate);

        assertTrue(movieService.getMovies().isEmpty());
    }

    @Test
    @DisplayName("只有資料庫無法存取時才應退回內建電影目錄")
    void shouldUseFallbackCatalogWhenDatabaseIsUnavailable() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForList(anyString()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        movieService.setJdbcTemplate(jdbcTemplate);

        assertEquals(10, movieService.getMovies().size());
    }

    @Test
    @DisplayName("正式模式在資料庫不可用時不得回傳內建目錄")
    void shouldFailClosedWhenDatabaseIsUnavailableInProductionMode() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForList(anyString()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        movieService.setJdbcTemplate(jdbcTemplate);
        movieService.setFallbackEnabled(false);

        assertThrows(ServiceUnavailableException.class, movieService::getMovies);
    }

    @Test
    @DisplayName("正式模式讀取座位失敗時不得假裝全部座位可選")
    void shouldFailClosedWhenReservedSeatsCannotBeLoaded() {
        String movieId = "mv-01";
        String showtimeId = "mv-01-st1";
        Showtime showtime = movieService.getShowtime(movieId, showtimeId).orElseThrow();
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        MovieService productionService = spy(movieService);
        productionService.setJdbcTemplate(jdbcTemplate);
        productionService.setFallbackEnabled(false);
        doReturn(Optional.of(showtime)).when(productionService).getShowtime(movieId, showtimeId);
        when(jdbcTemplate.queryForList(
                contains("FROM member_tickets"),
                eq(String.class),
                any(),
                any(),
                any(),
                any()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        ServiceUnavailableException error = assertThrows(
                ServiceUnavailableException.class,
                () -> productionService.getSeatLayout(movieId, showtimeId));

        assertTrue(error.getMessage().contains("座位狀態暫時無法讀取"));
    }

    @Test
    @DisplayName("在沒有真實訂單時，座位佈局應該全部可用")
    void shouldHaveAllSeatsAvailableWithoutPersistedTickets() {
        // Given
        String movieId = "mv-01";
        String showtimeId = "mv-01-st1";

        // When
        SeatLayout seatLayout = movieService.getSeatLayout(movieId, showtimeId);

        // Then
        long reservedCount = seatLayout.getSeats().stream()
                .filter(seat -> seat.isReserved())
                .count();
        long availableCount = seatLayout.getSeats().stream()
                .filter(seat -> !seat.isReserved())
                .count();

        assertEquals(0, reservedCount, "沒有真實訂單時不應有預設佔位");
        assertEquals(96, availableCount, "沒有真實訂單時應全部可用");
        assertEquals(96, reservedCount + availableCount, "總座位數應該是 96");
    }

    @Test
    @DisplayName("相同場次的座位佈局應該保持一致")
    void shouldReturnConsistentSeatLayoutForSameShowtime() {
        // Given
        String movieId = "mv-01";
        String showtimeId = "mv-01-st1";

        // When
        SeatLayout layout1 = movieService.getSeatLayout(movieId, showtimeId);
        SeatLayout layout2 = movieService.getSeatLayout(movieId, showtimeId);

        // Then
        assertEquals(layout1.getSeats().size(), layout2.getSeats().size(), 
                "兩次獲取的座位數量應該相同");
        
        for (int i = 0; i < layout1.getSeats().size(); i++) {
            assertEquals(layout1.getSeats().get(i).getSeatId(), 
                        layout2.getSeats().get(i).getSeatId(),
                        "座位 ID 應該相同");
            assertEquals(layout1.getSeats().get(i).isReserved(), 
                        layout2.getSeats().get(i).isReserved(),
                        "座位預訂狀態應該相同");
        }
    }

    @Test
    @DisplayName("更新海報網址時應回寫到目前有效電影資料")
    void shouldUpdatePosterUrlInEffectiveCatalog() {
        movieService.updatePosterUrl("mv-01", "https://example.com/new-poster.jpg", "test-admin");

        Optional<Movie> movie = movieService.getMovieWithAvailability("mv-01");
        assertTrue(movie.isPresent());
        assertEquals("https://example.com/new-poster.jpg", movie.get().getPosterUrl());
    }

    @Test
    @DisplayName("更新海報網址時應拒絕 http 連結")
    void shouldRejectHttpPosterUrl() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> movieService.updatePosterUrl("mv-01", "http://example.com/unsafe.jpg", "test-admin"));
        assertTrue(ex.getMessage().contains("https://") || ex.getMessage().contains("/images/"));
    }

    @Test
    @DisplayName("更新海報網址時電影不存在應拋錯")
    void shouldThrowWhenUpdatingPosterForUnknownMovie() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> movieService.updatePosterUrl("mv-999", "https://example.com/new-poster.jpg", "test-admin"));
        assertTrue(ex.getMessage().contains("找不到電影"));
    }
}
