package com.example.cinema.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.model.Movie;
import com.example.cinema.model.Showtime;

/**
 * Owns showtime overrides, schedule locking, conflict checks and booking guards.
 */
@Service
public class MovieScheduleService {

    private JdbcTemplate jdbcTemplate;
    private boolean fallbackEnabled;

    @Autowired(required = false)
    void setJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Value("${app.data-access.fallback-enabled:false}")
    void setFallbackEnabledFromProperty(boolean fallbackEnabled) {
        this.fallbackEnabled = fallbackEnabled;
    }

    void configureJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void configureFallbackEnabled(boolean fallbackEnabled) {
        this.fallbackEnabled = fallbackEnabled;
    }

    Map<String, Movie> applyOverrides(Map<String, Movie> catalog) {
        if (catalog == null || catalog.isEmpty()) {
            return catalog == null ? Map.of() : catalog;
        }
        Map<String, List<ShowtimeOverrideRow>> overrides = loadOverridesByMovieIds(catalog.keySet());
        Map<String, Movie> mapped = new LinkedHashMap<>();
        for (Map.Entry<String, Movie> entry : catalog.entrySet()) {
            mapped.put(entry.getKey(), movieWithOverrides(entry.getValue(), overrides.get(entry.getKey())));
        }
        return mapped;
    }

    List<Showtime> listConfiguredShowtimes(Movie movie) {
        if (movie == null) {
            return List.of();
        }
        Movie configured = applyOverrides(Collections.singletonMap(movie.getId(), movie)).get(movie.getId());
        return configured.getShowtimes().stream()
                .sorted((first, second) -> Integer.compare(
                        operationalMinute(LocalTime.parse(first.getStartTime())),
                        operationalMinute(LocalTime.parse(second.getStartTime()))))
                .toList();
    }

    @Transactional
    void saveShowtimeOverride(
            String movieId,
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium,
            String operator,
            Supplier<Map<String, Movie>> loadCatalog) {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("資料庫尚未就緒，無法寫入場次。");
        }
        lockScheduleAndMovie(movieId, true);

        // Start the catalog read after acquiring the locks, so it includes the last committed edit.
        Map<String, Movie> catalog = loadCatalog.get();
        Movie movie = catalog.get(movieId);
        Showtime current = movie == null ? null : movie.getShowtimes().stream()
                .filter(showtime -> showtimeId.equals(showtime.getId()))
                .findFirst()
                .orElse(null);
        if (current != null) {
            boolean changed = !startTime.equals(current.getStartTime())
                    || durationMinutes != current.getDurationMinutes()
                    || !auditorium.equals(current.getAuditorium());
            if (changed) {
                assertNoActiveTickets(movieId, showtimeId);
            }
        }
        assertNoShowtimeConflict(movieId, showtimeId, startTime, durationMinutes, auditorium, catalog.values());

        int updated = jdbcTemplate.update(
                "UPDATE showtime_overrides SET start_time = ?, duration_minutes = ?, auditorium = ?, enabled = 1, updated_by = ? " +
                        "WHERE movie_id = ? AND showtime_id = ?",
                startTime, durationMinutes, auditorium, operator, movieId, showtimeId);
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO showtime_overrides (movie_id, showtime_id, start_time, duration_minutes, auditorium, enabled, updated_by) " +
                            "VALUES (?, ?, ?, ?, ?, 1, ?)",
                    movieId, showtimeId, startTime, durationMinutes, auditorium, operator);
        }
    }

    @Transactional
    void disableShowtime(String movieId, String showtimeId, String operator) {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("資料庫尚未就緒，無法更新場次。");
        }
        lockScheduleAndMovie(movieId, true);
        assertNoActiveTickets(movieId, showtimeId);
        int updated = jdbcTemplate.update(
                "UPDATE showtime_overrides SET enabled = 0, updated_by = ? WHERE movie_id = ? AND showtime_id = ?",
                operator, movieId, showtimeId);
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO showtime_overrides (movie_id, showtime_id, start_time, duration_minutes, auditorium, enabled, updated_by) " +
                            "VALUES (?, ?, '00:00', 120, '未設定', 0, ?)",
                    movieId, showtimeId, operator);
        }
    }

    void lockScheduleAndMovie(String movieId, boolean requireEnabled) {
        lockSchedule();
        try {
            List<Integer> movieStates = jdbcTemplate.query(
                    "SELECT enabled FROM movie_catalog WHERE movie_id = ? FOR UPDATE",
                    (rs, rowNum) -> rs.getInt("enabled"),
                    movieId);
            if (movieStates.isEmpty() || (requireEnabled && movieStates.get(0).intValue() == 0)) {
                throw new IllegalArgumentException("找不到已上架電影：" + movieId);
            }
        } catch (DataAccessException ex) {
            throw new ServiceUnavailableException("無法鎖定場次排程，請確認資料庫 migration 已完成。", ex);
        }
    }

    void lockSchedule() {
        try {
            List<Integer> scheduleLocks = jdbcTemplate.query(
                    "SELECT lock_id FROM cinema_schedule_lock WHERE lock_id = 1 FOR UPDATE",
                    (rs, rowNum) -> rs.getInt("lock_id"));
            if (scheduleLocks.isEmpty()) {
                throw new ServiceUnavailableException("場次排程鎖尚未初始化。");
            }
        } catch (DataAccessException ex) {
            throw new ServiceUnavailableException("無法鎖定場次排程，請確認資料庫 migration 已完成。", ex);
        }
    }

    void assertActiveScheduleHasNoConflicts(Collection<Movie> movies) {
        List<ScheduleEntry> entries = activeScheduleEntries(movies);
        for (int i = 0; i < entries.size(); i++) {
            for (int j = i + 1; j < entries.size(); j++) {
                ScheduleEntry first = entries.get(i);
                ScheduleEntry second = entries.get(j);
                if (first.auditorium().equals(second.auditorium()) && overlaps(first, second)) {
                    throw new IllegalArgumentException(
                            "電影上架後會造成場次重疊：" + first.movieId() + "/" + first.showtimeId()
                                    + " 與 " + second.movieId() + "/" + second.showtimeId() + "。");
                }
            }
        }
    }

    void assertMovieCanBeDisabled(String movieId) {
        if (jdbcTemplate == null) {
            return;
        }

        try {
            // Order creation locks this same row before persisting an order.
            jdbcTemplate.query(
                    "SELECT enabled FROM movie_catalog WHERE movie_id = ? FOR UPDATE",
                    (rs, rowNum) -> rs.getInt("enabled"),
                    movieId);

            Timestamp now = Timestamp.from(AppClock.nowInstant());
            Integer activeOrders = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM member_orders " +
                            "WHERE movie_id = ? AND status IN ('PENDING', 'FAILED', 'PAID') " +
                            "AND (show_start_at IS NULL OR show_start_at > ?)",
                    Integer.class,
                    movieId,
                    now);
            Integer futureSeatHolds = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM member_tickets WHERE movie_id = ? AND show_start_at > ?",
                    Integer.class,
                    movieId,
                    now);
            if ((activeOrders != null && activeOrders.intValue() > 0)
                    || (futureSeatHolds != null && futureSeatHolds.intValue() > 0)) {
                throw new IllegalStateException("此電影仍有未來有效訂單或鎖位，無法停用。");
            }
        } catch (DataAccessException ex) {
            if (fallbackEnabled) {
                return;
            }
            throw new ServiceUnavailableException("無法確認電影訂單與鎖位狀態。", ex);
        }
    }

    private void assertNoActiveTickets(String movieId, String showtimeId) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM member_tickets " +
                            "WHERE movie_id = ? AND showtime_id = ? AND show_start_at > ?",
                    Integer.class,
                    movieId,
                    showtimeId,
                    Timestamp.from(AppClock.nowInstant()));
            if (count != null && count.intValue() > 0) {
                throw new IllegalStateException("此場次已有有效訂單或鎖位，無法修改或停用。");
            }
        } catch (DataAccessException ex) {
            throw new IllegalStateException("無法確認場次訂單狀態，請稍後再試。", ex);
        }
    }

    private void assertNoShowtimeConflict(
            String movieId,
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium,
            Collection<Movie> activeMovies) {
        ScheduleEntry proposed = new ScheduleEntry(movieId, showtimeId, startTime, durationMinutes, auditorium);
        for (ScheduleEntry existing : activeScheduleEntries(activeMovies)) {
            if (existing.sameIdentity(proposed)) {
                continue;
            }
            if (existing.auditorium().equals(proposed.auditorium()) && overlaps(existing, proposed)) {
                throw new IllegalArgumentException(
                        "場次與 " + existing.movieId() + "/" + existing.showtimeId()
                                + "（" + existing.startTime() + "，" + existing.auditorium() + "）時間重疊。");
            }
        }
    }

    private List<ScheduleEntry> activeScheduleEntries(Collection<Movie> movies) {
        List<ScheduleEntry> entries = new ArrayList<>();
        if (movies == null) {
            return entries;
        }
        for (Movie movie : movies) {
            if (movie == null || movie.getShowtimes() == null) {
                continue;
            }
            for (Showtime showtime : movie.getShowtimes()) {
                entries.add(new ScheduleEntry(
                        movie.getId(),
                        showtime.getId(),
                        showtime.getStartTime(),
                        showtime.getDurationMinutes(),
                        showtime.getAuditorium()));
            }
        }
        return entries;
    }

    private Map<String, List<ShowtimeOverrideRow>> loadOverridesByMovieIds(Collection<String> movieIds) {
        Map<String, List<ShowtimeOverrideRow>> overridesByMovie = new HashMap<>();
        if (jdbcTemplate == null || movieIds == null || movieIds.isEmpty()) {
            return overridesByMovie;
        }
        List<String> ids = movieIds.stream()
                .filter(java.util.Objects::nonNull)
                .filter(id -> !id.isBlank())
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return overridesByMovie;
        }

        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        String sql = "SELECT movie_id, showtime_id, start_time, duration_minutes, auditorium, enabled " +
                "FROM showtime_overrides WHERE movie_id IN (" + placeholders + ")";
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, ids.toArray());
            for (Map<String, Object> row : rows) {
                String movieId = String.valueOf(row.get("movie_id"));
                ShowtimeOverrideRow override = new ShowtimeOverrideRow(
                        String.valueOf(row.get("showtime_id")),
                        String.valueOf(row.get("start_time")),
                        ((Number) row.get("duration_minutes")).intValue(),
                        String.valueOf(row.get("auditorium")),
                        databaseBoolean(row.get("enabled")));
                overridesByMovie.computeIfAbsent(movieId, ignored -> new ArrayList<>()).add(override);
            }
        } catch (DataAccessException ex) {
            if (!fallbackEnabled) {
                throw new ServiceUnavailableException("場次設定暫時無法讀取。", ex);
            }
            return Map.of();
        }
        return overridesByMovie;
    }

    private Movie movieWithOverrides(Movie movie, List<ShowtimeOverrideRow> overrides) {
        if (movie == null) {
            return movie;
        }
        Map<String, Showtime> map = new LinkedHashMap<>();
        for (Showtime showtime : movie.getShowtimes()) {
            map.put(showtime.getId(), showtime);
        }

        if (overrides != null) {
            for (ShowtimeOverrideRow row : overrides) {
                if (!row.enabled()) {
                    map.remove(row.showtimeId());
                    continue;
                }
                map.put(
                        row.showtimeId(),
                        new Showtime(row.showtimeId(), row.startTime(), row.durationMinutes(), row.auditorium()));
            }
        }

        List<Showtime> result = map.values().stream()
                .sorted((first, second) -> Integer.compare(
                        operationalMinute(LocalTime.parse(first.getStartTime())),
                        operationalMinute(LocalTime.parse(second.getStartTime()))))
                .toList();
        return new Movie(
                movie.getId(),
                movie.getTitle(),
                movie.getSubtitle(),
                movie.getPosterUrl(),
                movie.getCarouselImageUrl(),
                movie.getDescription(),
                result);
    }

    private static boolean databaseBoolean(Object value) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue;
        }
        return value instanceof Number number && number.intValue() != 0;
    }

    private static int operationalMinute(LocalTime start) {
        return BookingWindowService.operationalMinute(start);
    }

    private static boolean overlaps(ScheduleEntry first, ScheduleEntry second) {
        int firstStart = operationalMinute(LocalTime.parse(first.startTime()));
        int secondStart = operationalMinute(LocalTime.parse(second.startTime()));
        int firstEnd = firstStart + first.durationMinutes();
        int secondEnd = secondStart + second.durationMinutes();
        return firstStart < secondEnd && secondStart < firstEnd;
    }

    private record ShowtimeOverrideRow(
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium,
            boolean enabled) {
    }

    private record ScheduleEntry(
            String movieId,
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium) {

        private boolean sameIdentity(ScheduleEntry other) {
            return movieId.equals(other.movieId()) && showtimeId.equals(other.showtimeId());
        }
    }
}
