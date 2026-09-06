package com.example.cinema.service;

import java.time.LocalTime;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.exception.TicketPurchaseRuleViolationException;
import com.example.cinema.model.Movie;
import com.example.cinema.model.SeatLayout;
import com.example.cinema.model.SeatStatus;
import com.example.cinema.model.Showtime;
import com.example.cinema.model.ShowtimeDetails;

@Service
public class MovieService {

    private static final int ROW_COUNT = 12;
    private static final int COLUMN_COUNT = 8;
    private static final LocalTime BOOKING_OPEN_TIME = LocalTime.of(7, 0);
    private static final LocalTime BOOKING_WARNING_TIME = LocalTime.of(22, 40);
    private static final LocalTime BOOKING_CLOSE_TIME = LocalTime.of(22, 45);
    private static final LocalTime OPERATIONAL_DAY_START = LocalTime.of(5, 0);
    private static final Pattern RESOURCE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,49}$");

    private final Map<String, Movie> fallbackCatalog;
    @Value("${app.order.pending-timeout-minutes:15}")
    private int pendingTimeoutMinutes;
    @Value("${app.data-access.fallback-enabled:false}")
    private boolean fallbackEnabled;
    private JdbcTemplate jdbcTemplate;

    public MovieService() {
        List<Movie> seeds = List.of(
                createMovie(
                        "mv-01",
                        "貓砂:第二部",
                        "",
                        "/images/貓砂-poster.webp",
                        "/images/貓砂-carousel.webp",
                        "保羅貓崔迪與貓妮以及弗瑞曼貓人聯手,向毀滅他家族的陰謀者展開報復。",
                        showtimes("mv-01", 166,
                                at(1, "20:10", "1號廳"))),

                createMovie(
                        "mv-02",
                        "貓本海默",
                        "",
                        "/images/貓本海默-poster.webp",
                        "/images/貓本海默-carousel.webp",
                        "貓伯特貓本海默的一生,從他在原子彈研發中的角色,到他面臨的道德困境。",
                        showtimes("mv-02", 180,
                                at(1, "08:50", "1號廳"),
                                at(2, "11:45", "2號廳"),
                                at(3, "12:35", "3號廳"),
                                at(4, "18:25", "2號廳"),
                                at(5, "22:15", "3號廳"))),

                createMovie(
                        "mv-03",
                        "狗狗人:穿越新宇宙",
                        "",
                        "/images/狗狗人-poster.webp",
                        "/images/狗狗人-carousel.webp",
                        "狗爾斯摩拉斯再次穿越多重宇宙,與其他狗狗人並肩作戰。",
                        showtimes("mv-03", 140,
                                at(1, "14:25", "1號廳"))),

                createMovie(
                        "mv-04",
                        "星際貓攻隊3",
                        "",
                        "/images/星際貓攻隊3-poster.webp",
                        "/images/星際貓攻隊3-carousel.webp",
                        "貓爵與他的團隊踏上一場全新的冒險,面對來自宇宙的威脅。",
                        showtimes("mv-04", 150,
                                at(2, "21:45", "2號廳"))),

                createMovie(
                        "mv-05",
                        "狗比",
                        "",
                        "/images/狗比-poster.webp",
                        "/images/狗比-carousel.webp",
                        "狗比與肯踏上現實世界的旅程,發現真實生活的美好與挑戰。",
                        showtimes("mv-05", 114,
                                at(1, "12:10", "1號廳"))),

                createMovie("mv-06", "不可能的任務-貓咪神算", "",
                        "/images/不可能的任務-貓咪神算-poster.webp",
                        "/images/不可能的任務-貓咪神算-carousel.webp",
                        "TICA 探員貓森韓特面對他職業生涯中最致命的任務。",
                        showtimes("mv-06", 163,
                                at(1, "17:05", "1號廳"))),

                createMovie(
                        "mv-07",
                        "捍衛狗狗4",
                        "",
                        "/images/捍衛狗狗4-poster.webp",
                        "/images/捍衛狗狗4-carousel.webp",
                        "約翰狗狗尋找擊敗高桌會的方法,以贏回他的自由。",
                        showtimes("mv-07", 169,
                                at(3, "16:00", "3號廳"),
                                at(1, "23:15", "1號廳"))),

                createMovie(
                        "mv-08",
                        "貓貓俠",
                        "",
                        "/images/貓貓俠-poster.webp",
                        "/images/貓貓俠-carousel.webp",
                        "布魯斯貓恩在高譚市擔任蝙蝠俠的第二年,追蹤一名殘忍的連環殺手。",
                        showtimes("mv-08", 176,
                                at(2, "15:05", "2號廳"))),

                createMovie(
                        "mv-09",
                        "阿凡狗_誰之道",
                        "",
                        "/images/阿凡狗_誰之道-poster.webp",
                        "/images/阿凡狗_誰之道-carousel.webp",
                        "狗克蘇里與狗蒂莉在潘朵拉星球建立家庭,面對新的威脅。",
                        showtimes("mv-09", 192,
                                at(3, "09:00", "3號廳"))),

                createMovie(
                        "mv-10",
                        "黑貓-烏干達萬歲",
                        "",
                        "/images/黑貓-烏干達萬歲-poster.webp",
                        "/images/黑貓-烏干達萬歲-carousel.webp",
                        "烏干達王國的領袖們為了保護國家,與強大的海底王國對抗。",
                        showtimes("mv-10", 161,
                                at(2, "08:40", "2號廳"),
                                at(3, "19:10", "3號廳"))));

        this.fallbackCatalog = seeds.stream().collect(Collectors.toMap(Movie::getId, movie -> movie));
    }

    @Autowired(required = false)
    void setJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void setFallbackEnabled(boolean fallbackEnabled) {
        this.fallbackEnabled = fallbackEnabled;
    }

    public List<Movie> getMovies() {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, List<ShowtimeOverrideRow>> overrides = loadOverridesByMovieIds(catalog.keySet());
        return catalog.values().stream()
                .map(movie -> movieWithOverrides(movie, overrides.get(movie.getId())))
                .map(this::enrichMovie)
                .collect(Collectors.toList());
    }

    public Map<String, Movie> getMovieCatalogSnapshot(Collection<String> movieIds) {
        if (movieIds == null || movieIds.isEmpty()) {
            return Map.of();
        }
        List<String> requestedIds = movieIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .distinct()
                .toList();
        if (requestedIds.isEmpty()) {
            return Map.of();
        }

        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, List<ShowtimeOverrideRow>> overrides = loadOverridesByMovieIds(requestedIds);
        Map<String, Movie> snapshot = new LinkedHashMap<>();
        for (String movieId : requestedIds) {
            Movie movie = catalog.get(movieId);
            if (movie != null) {
                snapshot.put(movieId, movieWithOverrides(movie, overrides.get(movieId)));
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    public Optional<Movie> getMovieWithAvailability(String movieId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, List<ShowtimeOverrideRow>> overrides = loadOverridesByMovieIds(Collections.singleton(movieId));
        return Optional.ofNullable(catalog.get(movieId))
                .map(movie -> movieWithOverrides(movie, overrides.get(movie.getId())))
                .map(this::enrichMovie);
    }

    public Optional<Movie> getMovieWithUpcomingShowtimes(String movieId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, List<ShowtimeOverrideRow>> overrides = loadOverridesByMovieIds(Collections.singleton(movieId));
        return Optional.ofNullable(catalog.get(movieId))
                .map(movie -> movieWithOverrides(movie, overrides.get(movie.getId())))
                .map(this::enrichMovieForCustomer);
    }

    public Optional<Showtime> getShowtime(String movieId, String showtimeId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, List<ShowtimeOverrideRow>> overrides = loadOverridesByMovieIds(Collections.singleton(movieId));
        return Optional.ofNullable(catalog.get(movieId))
                .map(movie -> movieWithOverrides(movie, overrides.get(movie.getId())))
                .flatMap(movie -> movie.getShowtimes().stream()
                        .filter(showtime -> showtime.getId().equals(showtimeId))
                        .findFirst());
    }

    public List<MovieCatalogItem> listCatalogItems() {
        return effectiveCatalog().values().stream()
                .map(m -> new MovieCatalogItem(m.getId(), m.getTitle()))
                .sorted(Comparator.comparing(MovieCatalogItem::title))
                .toList();
    }

    public List<Showtime> listConfiguredShowtimes(String movieId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Movie movie = catalog.get(movieId);
        if (movie == null) {
            return List.of();
        }
        Movie configured = movieWithOverrides(movie, loadOverridesByMovieIds(Collections.singleton(movieId)).get(movieId));
        return configured.getShowtimes().stream()
                .sorted(Comparator.comparing(s -> normalizeShowtimeTime(LocalTime.parse(s.getStartTime()))))
                .toList();
    }

    public List<MovieAdminItem> listMovieAdminItems() {
        Optional<List<MovieAdminItem>> fromDb = loadMovieAdminItemsFromDatabase();
        if (fromDb.isPresent()) {
            return fromDb.get();
        }
        requireFallbackEnabled("電影管理資料暫時無法讀取。", null);
        return fallbackCatalog.values().stream()
                .map(movie -> new MovieAdminItem(
                        movie.getId(),
                        movie.getTitle(),
                        movie.getSubtitle(),
                        movie.getPosterUrl(),
                        movie.getCarouselImageUrl(),
                        movie.getDescription(),
                        true,
                        0))
                .sorted(Comparator.comparing(MovieAdminItem::id))
                .toList();
    }

    public Optional<MovieAdminItem> getMovieAdminItem(String movieId) {
        if (movieId == null || movieId.isBlank()) {
            return Optional.empty();
        }
        String safeMovieId = movieId.trim();
        return listMovieAdminItems().stream()
                .filter(item -> safeMovieId.equals(item.id()))
                .findFirst();
    }

    @Transactional
    public void saveMovieCatalog(
            String movieId,
            String title,
            String subtitle,
            String posterUrl,
            String carouselImageUrl,
            String description,
            int sortOrder,
            boolean enabled,
            String operator) {
        String safeMovieId = normalizeId(movieId, "movieId");
        String safeTitle = normalizeMovieTitle(title);
        String safeSubtitle = normalizeOptional(subtitle, 120);
        String safePosterUrl = normalizePosterUrl(posterUrl);
        String safeCarouselImageUrl = normalizePosterUrl(carouselImageUrl);
        String safeDescription = normalizeOptional(description, 1000);
        int safeSortOrder = Math.max(0, Math.min(10_000, sortOrder));
        String safeOperator = operator == null || operator.isBlank() ? "unknown" : operator.trim();

        if (!enabled) {
            assertMovieCanBeDisabled(safeMovieId);
        }

        boolean updated = false;
        boolean useFallback = jdbcTemplate == null;
        if (jdbcTemplate != null) {
            try {
                if (enabled) {
                    lockSchedule();
                }
                jdbcTemplate.update(
                        "INSERT INTO movie_catalog (movie_id, title, subtitle, poster_url, carousel_image_url, description, enabled, sort_order) " +
                                "VALUES (?, ?, ?, ?, ?, ?, ?, ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "title = VALUES(title), subtitle = VALUES(subtitle), poster_url = VALUES(poster_url), " +
                                "carousel_image_url = VALUES(carousel_image_url), description = VALUES(description), " +
                                "enabled = VALUES(enabled), sort_order = VALUES(sort_order)",
                        safeMovieId,
                        safeTitle,
                        safeSubtitle,
                        safePosterUrl,
                        safeCarouselImageUrl,
                        safeDescription,
                        enabled ? 1 : 0,
                        safeSortOrder);
                updated = true;
                if (enabled) {
                    assertActiveScheduleHasNoConflicts();
                }
            } catch (DataAccessException ex) {
                if (!fallbackEnabled) {
                    throw new ServiceUnavailableException("電影資料暫時無法儲存。", ex);
                }
                useFallback = true;
            }
        }

        if (useFallback) {
            requireFallbackEnabled("電影資料暫時無法儲存。", null);
            Movie current = fallbackCatalog.get(safeMovieId);
            if (!enabled) {
                fallbackCatalog.remove(safeMovieId);
                updated = true;
            } else {
                List<Showtime> showtimes = current != null ? current.getShowtimes() : List.of();
                fallbackCatalog.put(
                        safeMovieId,
                        new Movie(
                                safeMovieId,
                                safeTitle,
                                safeSubtitle,
                                safePosterUrl,
                                safeCarouselImageUrl,
                                safeDescription,
                                showtimes));
                updated = true;
            }
        }

        if (!updated) {
            throw new IllegalStateException("電影資料儲存失敗。");
        }

        appendAuditLog(
                safeOperator,
                "MOVIE_CATALOG_SAVE",
                safeMovieId,
                "enabled=" + (enabled ? 1 : 0) + ",sortOrder=" + safeSortOrder);
    }

    @Transactional
    public void setMovieEnabled(String movieId, boolean enabled, String operator) {
        String safeMovieId = normalizeId(movieId, "movieId");
        String safeOperator = operator == null || operator.isBlank() ? "unknown" : operator.trim();

        if (!enabled) {
            assertMovieCanBeDisabled(safeMovieId);
        } else if (jdbcTemplate != null) {
            lockScheduleAndMovie(safeMovieId, false);
        }

        boolean updated = false;
        boolean databaseUnavailable = jdbcTemplate == null;

        if (jdbcTemplate != null) {
            try {
                int count = jdbcTemplate.update(
                        "UPDATE movie_catalog SET enabled = ? WHERE movie_id = ?",
                        enabled ? 1 : 0,
                        safeMovieId);
                updated = count > 0;
                if (updated && enabled) {
                    assertActiveScheduleHasNoConflicts();
                }
            } catch (DataAccessException ex) {
                databaseUnavailable = true;
                if (!fallbackEnabled) {
                    throw new ServiceUnavailableException("電影狀態暫時無法更新。", ex);
                }
            }
        }

        if (!updated && databaseUnavailable) {
            requireFallbackEnabled("電影狀態暫時無法更新。", null);
            if (enabled) {
                Movie movie = fallbackCatalog.get(safeMovieId);
                if (movie == null) {
                    throw new IllegalArgumentException("找不到電影：" + safeMovieId);
                }
                fallbackCatalog.put(safeMovieId, movie);
                updated = true;
            } else {
                updated = fallbackCatalog.remove(safeMovieId) != null;
            }
        }

        if (!updated) {
            throw new IllegalArgumentException("找不到電影：" + safeMovieId);
        }

        appendAuditLog(
                safeOperator,
                "MOVIE_CATALOG_TOGGLE",
                safeMovieId,
                "enabled=" + (enabled ? 1 : 0));
    }

    /**
     * Uses the movie row as the shared lock between order creation and movie disabling.
     * The caller's transaction keeps the lock until the order is committed or rolled back.
     */
    public void assertMovieEnabledForOrder(String movieId) {
        String safeMovieId = normalizeId(movieId, "movieId");
        if (jdbcTemplate == null) {
            requireFallbackMovie(safeMovieId);
            return;
        }

        try {
            List<Integer> states = jdbcTemplate.query(
                    "SELECT enabled FROM movie_catalog WHERE movie_id = ? FOR UPDATE",
                    (rs, rowNum) -> rs.getInt("enabled"),
                    safeMovieId);
            if (!states.isEmpty()) {
                if (states.get(0).intValue() == 0) {
                    throw new TicketPurchaseRuleViolationException("電影目前未上架，無法建立訂單。");
                }
                return;
            }
        } catch (DataAccessException ex) {
            if (!fallbackEnabled) {
                throw new ServiceUnavailableException("無法確認電影上架狀態。", ex);
            }
            requireFallbackMovie(safeMovieId);
            return;
        }

        if (fallbackEnabled && fallbackCatalog.containsKey(safeMovieId)) {
            return;
        }
        throw new TicketPurchaseRuleViolationException("電影目前未上架，無法建立訂單。");
    }

    @Transactional
    public void saveShowtimeOverride(
            String movieId,
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium,
            String operator) {
        String safeMovieId = normalizeId(movieId, "movieId");
        String safeShowtimeId = normalizeId(showtimeId, "showtimeId");
        String safeStartTime = normalizeStartTime(startTime);
        int safeDuration = Math.max(30, Math.min(400, durationMinutes));
        String safeAuditorium = normalizeAuditorium(auditorium);
        String safeOperator = operator == null || operator.isBlank() ? "unknown" : operator.trim();

        if (jdbcTemplate == null) {
            throw new IllegalStateException("資料庫尚未就緒，無法寫入場次。");
        }
        lockScheduleAndMovie(safeMovieId, true);

        getShowtime(safeMovieId, safeShowtimeId).ifPresent(current -> {
            boolean changed = !safeStartTime.equals(current.getStartTime())
                    || safeDuration != current.getDurationMinutes()
                    || !safeAuditorium.equals(current.getAuditorium());
            if (changed) {
                assertNoActiveTickets(safeMovieId, safeShowtimeId);
            }
        });
        assertNoShowtimeConflict(
                safeMovieId,
                safeShowtimeId,
                safeStartTime,
                safeDuration,
                safeAuditorium);

        int updated = jdbcTemplate.update(
                "UPDATE showtime_overrides SET start_time = ?, duration_minutes = ?, auditorium = ?, enabled = 1, updated_by = ? " +
                        "WHERE movie_id = ? AND showtime_id = ?",
                safeStartTime, safeDuration, safeAuditorium, safeOperator, safeMovieId, safeShowtimeId);
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO showtime_overrides (movie_id, showtime_id, start_time, duration_minutes, auditorium, enabled, updated_by) " +
                            "VALUES (?, ?, ?, ?, ?, 1, ?)",
                    safeMovieId, safeShowtimeId, safeStartTime, safeDuration, safeAuditorium, safeOperator);
        }
    }

    private Map<String, Movie> effectiveCatalog() {
        Optional<Map<String, Movie>> catalog = loadCatalogFromDatabase();
        if (catalog.isPresent()) {
            return catalog.get();
        }
        requireFallbackEnabled("電影目錄暫時無法讀取。", null);
        return fallbackCatalog;
    }

    private Optional<Map<String, Movie>> loadCatalogFromDatabase() {
        if (jdbcTemplate == null) {
            return Optional.empty();
        }
        try {
            List<Map<String, Object>> movieRows = jdbcTemplate.queryForList(
                    "SELECT movie_id, title, subtitle, poster_url, carousel_image_url, description, sort_order " +
                            "FROM movie_catalog WHERE enabled = 1 ORDER BY sort_order ASC, movie_id ASC");
            if (movieRows.isEmpty()) {
                return Optional.of(Map.of());
            }

            List<Map<String, Object>> showtimeRows = loadMovieShowtimeRows();

            Map<String, List<Showtime>> showtimesByMovie = new HashMap<>();
            for (Map<String, Object> row : showtimeRows) {
                String movieId = String.valueOf(row.get("movie_id"));
                String showtimeId = String.valueOf(row.get("showtime_id"));
                String startTime = String.valueOf(row.get("start_time"));
                int duration = ((Number) row.get("duration_minutes")).intValue();
                String auditorium = String.valueOf(row.get("auditorium"));
                showtimesByMovie.computeIfAbsent(movieId, ignored -> new ArrayList<>())
                        .add(new Showtime(showtimeId, startTime, duration, auditorium));
            }

            Map<String, Movie> mapped = new LinkedHashMap<>();
            for (Map<String, Object> row : movieRows) {
                String movieId = String.valueOf(row.get("movie_id"));
                List<Showtime> showtimes = showtimesByMovie.getOrDefault(movieId, List.of());
                String posterUrl = row.get("poster_url") == null ? "" : String.valueOf(row.get("poster_url"));
                String carouselImageUrl = row.get("carousel_image_url") == null
                        ? posterUrl
                        : String.valueOf(row.get("carousel_image_url"));
                mapped.put(movieId,
                        new Movie(
                                movieId,
                                String.valueOf(row.get("title")),
                                row.get("subtitle") == null ? "" : String.valueOf(row.get("subtitle")),
                                posterUrl,
                                carouselImageUrl,
                                row.get("description") == null ? "" : String.valueOf(row.get("description")),
                                showtimes));
            }
            return Optional.of(mapped);
        } catch (DataAccessException ex) {
            if (!fallbackEnabled) {
                throw new ServiceUnavailableException("電影目錄暫時無法讀取。", ex);
            }
            return Optional.empty();
        }
    }

    @Transactional
    public void disableShowtime(String movieId, String showtimeId, String operator) {
        String safeMovieId = normalizeId(movieId, "movieId");
        String safeShowtimeId = normalizeId(showtimeId, "showtimeId");
        String safeOperator = operator == null || operator.isBlank() ? "unknown" : operator.trim();
        if (jdbcTemplate == null) {
            throw new IllegalStateException("資料庫尚未就緒，無法更新場次。");
        }
        lockScheduleAndMovie(safeMovieId, true);
        assertNoActiveTickets(safeMovieId, safeShowtimeId);
        int updated = jdbcTemplate.update(
                "UPDATE showtime_overrides SET enabled = 0, updated_by = ? WHERE movie_id = ? AND showtime_id = ?",
                safeOperator, safeMovieId, safeShowtimeId);
        if (updated == 0) {
            jdbcTemplate.update(
                    "INSERT INTO showtime_overrides (movie_id, showtime_id, start_time, duration_minutes, auditorium, enabled, updated_by) " +
                            "VALUES (?, ?, '00:00', 120, '未設定', 0, ?)",
                    safeMovieId, safeShowtimeId, safeOperator);
        }
    }

    @Transactional
    public void updatePosterUrl(String movieId, String posterUrl, String operator) {
        String safeMovieId = normalizeId(movieId, "movieId");
        String safePosterUrl = normalizePosterUrl(posterUrl);
        String safeOperator = operator == null || operator.isBlank() ? "unknown" : operator.trim();

        boolean shouldFallback = jdbcTemplate == null;
        boolean updated = false;
        if (jdbcTemplate != null) {
            try {
                int count = jdbcTemplate.update(
                        "UPDATE movie_catalog SET poster_url = ? WHERE movie_id = ?",
                        safePosterUrl, safeMovieId);
                if (count <= 0) {
                    throw new IllegalArgumentException("找不到電影：" + safeMovieId);
                }
                updated = true;
            } catch (DataAccessException ex) {
                if (!fallbackEnabled) {
                    throw new ServiceUnavailableException("電影海報暫時無法更新。", ex);
                }
                shouldFallback = true;
            }
        }

        if (shouldFallback) {
            requireFallbackEnabled("電影海報暫時無法更新。", null);
            Movie current = fallbackCatalog.get(safeMovieId);
            if (current != null) {
                fallbackCatalog.put(
                        safeMovieId,
                        new Movie(
                                current.getId(),
                                current.getTitle(),
                                current.getSubtitle(),
                                safePosterUrl,
                                current.getCarouselImageUrl(),
                                current.getDescription(),
                                current.getShowtimes()));
                updated = true;
            }
        }

        if (!updated) {
            throw new IllegalArgumentException("找不到電影：" + safeMovieId);
        }

        if (jdbcTemplate != null) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO audit_logs (actor_type, actor_id, action, target_type, target_id, result, detail) " +
                                "VALUES ('EMPLOYEE', ?, 'MOVIE_POSTER_UPDATE', 'MOVIE', ?, 'SUCCESS', ?)",
                        safeOperator,
                        safeMovieId,
                        "poster_url=" + safePosterUrl);
            } catch (DataAccessException ignored) {
                // Ignore when audit table is unavailable in lightweight schemas.
            }
        }
    }

    public SeatLayout getSeatLayout(String movieId, String showtimeId) {
        return getShowtimeDetails(movieId, showtimeId).getSeatLayout();
    }

    public ShowtimeDetails getShowtimeDetails(String movieId, String showtimeId) {
        Showtime showtime = getShowtime(movieId, showtimeId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Showtime not found for movie " + movieId + " and id " + showtimeId));

        List<SeatStatus> seats = generateSeats(movieId, showtimeId);
        SeatLayout layout = new SeatLayout(showtimeId, ROW_COUNT, COLUMN_COUNT, seats);
        return new ShowtimeDetails(showtime, layout);
    }

    public LocalDate currentOperationalDate() {
        LocalDate today = AppClock.today();
        LocalTime now = AppClock.nowLocalTime();
        return now.isBefore(OPERATIONAL_DAY_START) ? today.minusDays(1) : today;
    }

    // Resolve screening start instant for current operational day.
    // This keeps date calculation stable and avoids silently rolling a past showtime to tomorrow.
    public Instant resolveShowStartInstant(String movieId, String showtimeId) {
        Showtime showtime = getShowtime(movieId, showtimeId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Showtime not found for movie " + movieId + " and id " + showtimeId));

        return resolveShowStartInstant(showtime);
    }

    public Instant resolveShowStartInstant(Showtime showtime) {
        if (showtime == null) {
            throw new IllegalArgumentException("Showtime is required");
        }
        LocalTime start = LocalTime.parse(showtime.getStartTime());
        LocalDate operationalDate = currentOperationalDate();
        LocalDate showDate = start.isBefore(OPERATIONAL_DAY_START) ? operationalDate.plusDays(1) : operationalDate;

        return ZonedDateTime.of(showDate, start, AppClock.zoneId()).toInstant();
    }

    public boolean isShowtimeOpenForPurchase(String movieId, String showtimeId) {
        try {
            if (!isBookingWindowOpenNow()) {
                return false;
            }
            return resolveShowStartInstant(movieId, showtimeId).isAfter(AppClock.nowInstant());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public boolean isBookingWindowOpenNow() {
        return isBookingWindowOpen(AppClock.nowLocalTime());
    }

    public BookingWindowStatus getBookingWindowStatus() {
        LocalTime now = AppClock.nowLocalTime();
        boolean open = isBookingWindowOpen(now);
        boolean warning = isBookingWarning(now);
        String message = "";
        if (warning) {
            message = "提醒：22:45 將強制停止訂票，請於 22:45 前完成付款。";
        } else if (!open) {
            if (now.isBefore(BOOKING_OPEN_TIME)) {
                message = "目前尚未開放訂票（每日 07:00 開放）。";
            } else {
                message = "今日訂票已於 22:45 截止，請明日 07:00 再次訂購。";
            }
        }
        return new BookingWindowStatus(open, warning, now, BOOKING_OPEN_TIME, BOOKING_CLOSE_TIME, message);
    }

    boolean isBookingWindowOpen(LocalTime now) {
        if (now == null) {
            return false;
        }
        return !now.isBefore(BOOKING_OPEN_TIME) && now.isBefore(BOOKING_CLOSE_TIME);
    }

    boolean isBookingWarning(LocalTime now) {
        if (now == null) {
            return false;
        }
        return !now.isBefore(BOOKING_WARNING_TIME) && now.isBefore(BOOKING_CLOSE_TIME);
    }

    private Movie enrichMovie(Movie movie) {
        List<Showtime> base = movie.getShowtimes();
        List<Showtime> upcoming = upcomingShowtimes(base);

        Set<String> bookableIds = upcoming.stream()
                .limit(2)
                .map(Showtime::getId)
                .collect(Collectors.toSet());

        List<Showtime> decorated = base.stream()
                .map(showtime -> showtime.withBookable(bookableIds.contains(showtime.getId())))
                .collect(Collectors.toList());

        return new Movie(movie.getId(), movie.getTitle(), movie.getSubtitle(),
                movie.getPosterUrl(), movie.getCarouselImageUrl(), movie.getDescription(), decorated);
    }

    private Movie enrichMovieForCustomer(Movie movie) {
        Movie enriched = enrichMovie(movie);
        List<Showtime> filtered = upcomingShowtimes(enriched.getShowtimes());
        return new Movie(
                enriched.getId(),
                enriched.getTitle(),
                enriched.getSubtitle(),
                enriched.getPosterUrl(),
                enriched.getCarouselImageUrl(),
                enriched.getDescription(),
                filtered);
    }

    private List<Showtime> upcomingShowtimes(List<Showtime> source) {
        if (!isBookingWindowOpenNow()) {
            return List.of();
        }

        int effectiveNow = operationalMinute(AppClock.nowLocalTime());

        List<Showtime> upcoming = new ArrayList<>();
        for (Showtime showtime : source) {
            LocalTime start = LocalTime.parse(showtime.getStartTime());
            int normalized = operationalMinute(start);
            if (normalized > effectiveNow) {
                upcoming.add(showtime);
            }
        }

        upcoming.sort(Comparator.comparing(s -> {
            LocalTime start = LocalTime.parse(s.getStartTime());
            return operationalMinute(start);
        }));
        return upcoming;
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
                String showtimeId = row.showtimeId();
                if (!row.enabled()) {
                    map.remove(showtimeId);
                    continue;
                }
                map.put(
                        showtimeId,
                        new Showtime(
                                showtimeId,
                                row.startTime(),
                                row.durationMinutes(),
                                row.auditorium()));
            }
        }

        List<Showtime> result = map.values().stream()
                .sorted(Comparator.comparing(s -> normalizeShowtimeTime(LocalTime.parse(s.getStartTime()))))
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

    private Map<String, List<ShowtimeOverrideRow>> loadOverridesByMovieIds(Collection<String> movieIds) {
        Map<String, List<ShowtimeOverrideRow>> overridesByMovie = new HashMap<>();
        if (jdbcTemplate == null || movieIds == null || movieIds.isEmpty()) {
            return overridesByMovie;
        }
        List<String> ids = movieIds.stream()
                .filter(Objects::nonNull)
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

    private List<Map<String, Object>> loadMovieShowtimeRows() {
        return jdbcTemplate.queryForList(
                "SELECT movie_id, showtime_id, start_time, duration_minutes, auditorium, sort_order " +
                        "FROM movie_showtimes WHERE enabled = 1 ORDER BY movie_id ASC, sort_order ASC, showtime_id ASC");
    }

    private Optional<List<MovieAdminItem>> loadMovieAdminItemsFromDatabase() {
        if (jdbcTemplate == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(jdbcTemplate.query(
                    "SELECT movie_id, title, subtitle, poster_url, carousel_image_url, description, enabled, sort_order " +
                            "FROM movie_catalog ORDER BY sort_order ASC, movie_id ASC",
                    (rs, rowNum) -> {
                        String posterUrl = rs.getString("poster_url");
                        String carouselImageUrl = rs.getString("carousel_image_url");
                        if (carouselImageUrl == null || carouselImageUrl.isBlank()) {
                            carouselImageUrl = posterUrl;
                        }
                        return new MovieAdminItem(
                                rs.getString("movie_id"),
                                rs.getString("title"),
                                rs.getString("subtitle"),
                                posterUrl,
                                carouselImageUrl,
                                rs.getString("description"),
                                rs.getInt("enabled") != 0,
                                rs.getInt("sort_order"));
                    }));
        } catch (DataAccessException ex) {
            if (!fallbackEnabled) {
                throw new ServiceUnavailableException("電影管理資料暫時無法讀取。", ex);
            }
            return Optional.empty();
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
                    java.sql.Timestamp.from(AppClock.nowInstant()));
            if (count != null && count.intValue() > 0) {
                throw new IllegalStateException("此場次已有有效訂單或鎖位，無法修改或停用。");
            }
        } catch (DataAccessException ex) {
            throw new IllegalStateException("無法確認場次訂單狀態，請稍後再試。", ex);
        }
    }

    private void lockScheduleAndMovie(String movieId, boolean requireEnabled) {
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

    private void lockSchedule() {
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

    private void assertNoShowtimeConflict(
            String movieId,
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium) {
        ScheduleEntry proposed = new ScheduleEntry(
                movieId,
                showtimeId,
                startTime,
                durationMinutes,
                auditorium);
        for (ScheduleEntry existing : activeScheduleEntries()) {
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

    private void assertActiveScheduleHasNoConflicts() {
        List<ScheduleEntry> entries = activeScheduleEntries();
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

    private List<ScheduleEntry> activeScheduleEntries() {
        List<ScheduleEntry> entries = new ArrayList<>();
        for (Movie movie : getMovies()) {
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

    private static boolean overlaps(ScheduleEntry first, ScheduleEntry second) {
        int firstStart = operationalMinute(LocalTime.parse(first.startTime()));
        int secondStart = operationalMinute(LocalTime.parse(second.startTime()));
        int firstEnd = firstStart + first.durationMinutes();
        int secondEnd = secondStart + second.durationMinutes();
        return firstStart < secondEnd && secondStart < firstEnd;
    }

    private void assertMovieCanBeDisabled(String movieId) {
        if (jdbcTemplate == null) {
            return;
        }

        try {
            // Order creation locks this same row before persisting an order.
            jdbcTemplate.query(
                    "SELECT enabled FROM movie_catalog WHERE movie_id = ? FOR UPDATE",
                    (rs, rowNum) -> rs.getInt("enabled"),
                    movieId);

            java.sql.Timestamp now = java.sql.Timestamp.from(AppClock.nowInstant());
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

    private void requireFallbackMovie(String movieId) {
        if (fallbackEnabled && fallbackCatalog.containsKey(movieId)) {
            return;
        }
        throw new TicketPurchaseRuleViolationException("電影目前未上架，無法建立訂單。");
    }

    private void appendAuditLog(String actorId, String action, String targetId, String detail) {
        if (jdbcTemplate == null) {
            return;
        }
        try {
            jdbcTemplate.update(
                    "INSERT INTO audit_logs (actor_type, actor_id, action, target_type, target_id, result, detail) " +
                            "VALUES ('EMPLOYEE', ?, ?, 'MOVIE', ?, 'SUCCESS', ?)",
                    actorId,
                    action,
                    targetId,
                    detail);
        } catch (DataAccessException ignored) {
            // Ignore when audit table is unavailable in lightweight schemas.
        }
    }

    private void requireFallbackEnabled(String message, Throwable cause) {
        if (fallbackEnabled) {
            return;
        }
        if (cause == null) {
            throw new ServiceUnavailableException(message);
        }
        throw new ServiceUnavailableException(message, cause);
    }

    private Movie createMovie(String id, String title, String subtitle, String posterUrl, String carouselImageUrl,
            String description, List<Showtime> showtimes) {
        return new Movie(id, title, subtitle, posterUrl, carouselImageUrl, description, showtimes);
    }

    private List<Showtime> showtimes(String movieId, int durationMinutes, ShowtimeSeed... seeds) {
        List<Showtime> entries = new ArrayList<>();
        for (ShowtimeSeed seed : seeds) {
            entries.add(new Showtime(
                    movieId + "-st" + seed.sequence(),
                    seed.startTime(),
                    durationMinutes,
                    seed.auditorium()));
        }
        return entries;
    }

    private static ShowtimeSeed at(int sequence, String startTime, String auditorium) {
        return new ShowtimeSeed(sequence, startTime, auditorium);
    }

    private List<SeatStatus> generateSeats(String movieId, String showtimeId) {
        Map<String, Boolean> reservedLookup = new HashMap<>();

        // Overlay real booked seats (persisted purchases).
        if (jdbcTemplate != null) {
            try {
                Instant showStartAt = resolveShowStartInstant(movieId, showtimeId);
                Instant holdThreshold = AppClock.nowInstant().minus(Math.max(1, pendingTimeoutMinutes), ChronoUnit.MINUTES);
                List<String> booked = jdbcTemplate.queryForList(
                        "SELECT mt.seat_id " +
                                "FROM member_tickets mt " +
                                "LEFT JOIN member_orders mo ON mo.id = mt.order_id " +
                                "WHERE mt.movie_id = ? AND mt.showtime_id = ? AND mt.show_start_at = ? " +
                                "AND (mt.order_id IS NULL OR mo.status = 'PAID' " +
                                "OR (mo.status IN ('PENDING', 'FAILED') AND mo.created_at >= ?))",
                        String.class,
                        movieId,
                        showtimeId,
                        java.sql.Timestamp.from(showStartAt),
                        java.sql.Timestamp.from(holdThreshold));
                for (String seatId : booked) {
                    if (seatId != null && !seatId.isBlank()) {
                        reservedLookup.put(seatId.trim(), Boolean.TRUE);
                    }
                }
            } catch (DataAccessException ex) {
                if (!fallbackEnabled) {
                    throw new ServiceUnavailableException("座位狀態暫時無法讀取。", ex);
                }
            }
        }

        List<SeatStatus> seats = new ArrayList<>(ROW_COUNT * COLUMN_COUNT);
        for (int row = 0; row < ROW_COUNT; row++) {
            for (int col = 0; col < COLUMN_COUNT; col++) {
                String seatId = buildSeatId(row, col);
                boolean reserved = reservedLookup.containsKey(seatId);
                seats.add(new SeatStatus(seatId, reserved));
            }
        }
        return seats;
    }

    private String buildSeatId(int row, int column) {
        char rowLetter = (char) ('A' + row);
        return rowLetter + String.format("%02d", column + 1);
    }

    static int operationalMinute(LocalTime start) {
        int minute = start.getHour() * 60 + start.getMinute();
        return start.isBefore(OPERATIONAL_DAY_START) ? minute + 24 * 60 : minute;
    }

    private static boolean databaseBoolean(Object value) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue;
        }
        return value instanceof Number number && number.intValue() != 0;
    }

    private static int normalizeShowtimeTime(LocalTime start) {
        return operationalMinute(start);
    }

    private static String normalizeId(String value, String fieldName) {
        String safe = value == null ? "" : value.trim();
        if (safe.isBlank()) {
            throw new IllegalArgumentException(fieldName + " 不可為空。");
        }
        if (!RESOURCE_ID_PATTERN.matcher(safe).matches()) {
            throw new IllegalArgumentException(fieldName + " 只能使用 1 至 50 碼英數字、點、底線或連字號。");
        }
        return safe;
    }

    private static String normalizeStartTime(String value) {
        String safe = value == null ? "" : value.trim();
        try {
            LocalTime.parse(safe);
        } catch (Exception ex) {
            throw new IllegalArgumentException("開演時間格式錯誤，請使用 HH:mm。");
        }
        return safe;
    }

    private static String normalizeAuditorium(String value) {
        String safe = value == null ? "" : value.trim();
        if (safe.isBlank()) {
            throw new IllegalArgumentException("影廳不可為空。");
        }
        return safe.length() > 100 ? safe.substring(0, 100) : safe;
    }

    private static String normalizeMovieTitle(String value) {
        String safe = value == null ? "" : value.trim();
        if (safe.isBlank()) {
            throw new IllegalArgumentException("電影名稱不可為空。");
        }
        return safe.length() > 120 ? safe.substring(0, 120) : safe;
    }

    private static String normalizeOptional(String value, int maxLength) {
        String safe = value == null ? "" : value.trim();
        return safe.length() > maxLength ? safe.substring(0, maxLength) : safe;
    }

    private static String normalizePosterUrl(String value) {
        String safe = value == null ? "" : value.trim();
        if (safe.isBlank()) {
            throw new IllegalArgumentException("海報網址不可為空。");
        }
        boolean allowExternal = safe.startsWith("https://");
        boolean allowLocal = safe.startsWith("/images/");
        if (!allowExternal && !allowLocal) {
            throw new IllegalArgumentException("海報網址格式錯誤，請使用 https:// 或 /images/ 開頭。");
        }
        return safe.length() > 500 ? safe.substring(0, 500) : safe;
    }

    public record BookingWindowStatus(
            boolean bookingOpen,
            boolean warning,
            LocalTime now,
            LocalTime openTime,
            LocalTime closeTime,
            String message) {
    }

    public record MovieCatalogItem(String id, String title) {
    }

    public record MovieAdminItem(
            String id,
            String title,
            String subtitle,
            String posterUrl,
            String carouselImageUrl,
            String description,
            boolean enabled,
            int sortOrder) {
    }

    private record ShowtimeOverrideRow(
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium,
            boolean enabled) {
    }

    private record ShowtimeSeed(int sequence, String startTime, String auditorium) {
    }

    private record ScheduleEntry(
            String movieId,
            String showtimeId,
            String startTime,
            int durationMinutes,
            String auditorium) {

        private boolean sameIdentity(ScheduleEntry other) {
            return movieId.equals(other.movieId) && showtimeId.equals(other.showtimeId);
        }
    }
}
