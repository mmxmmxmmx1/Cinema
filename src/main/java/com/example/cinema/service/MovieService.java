package com.example.cinema.service;

import java.time.LocalTime;
import java.time.LocalDate;
import java.time.Instant;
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
import com.example.cinema.model.Showtime;
import com.example.cinema.model.ShowtimeDetails;

@Service
public class MovieService {

    private static final Pattern RESOURCE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,49}$");

    private final Map<String, Movie> fallbackCatalog;
    private boolean fallbackEnabled;
    private JdbcTemplate jdbcTemplate;
    private BookingWindowService bookingWindowService = new BookingWindowService();
    private SeatAvailabilityService seatAvailabilityService = new SeatAvailabilityService();
    private MovieScheduleService movieScheduleService = new MovieScheduleService();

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
        this.seatAvailabilityService.configureJdbcTemplate(jdbcTemplate);
        this.movieScheduleService.configureJdbcTemplate(jdbcTemplate);
    }

    @Autowired(required = false)
    void setBookingWindowService(BookingWindowService bookingWindowService) {
        if (bookingWindowService != null) {
            this.bookingWindowService = bookingWindowService;
        }
    }

    @Autowired(required = false)
    void setSeatAvailabilityService(SeatAvailabilityService seatAvailabilityService) {
        if (seatAvailabilityService != null) {
            this.seatAvailabilityService = seatAvailabilityService;
            this.seatAvailabilityService.configureJdbcTemplate(jdbcTemplate);
            this.seatAvailabilityService.configureFallbackEnabled(fallbackEnabled);
        }
    }

    @Autowired(required = false)
    void setMovieScheduleService(MovieScheduleService movieScheduleService) {
        if (movieScheduleService != null) {
            this.movieScheduleService = movieScheduleService;
            this.movieScheduleService.configureJdbcTemplate(jdbcTemplate);
            this.movieScheduleService.configureFallbackEnabled(fallbackEnabled);
        }
    }

    @Value("${app.data-access.fallback-enabled:false}")
    void setFallbackEnabledFromProperty(boolean fallbackEnabled) {
        setFallbackEnabled(fallbackEnabled);
    }

    void setFallbackEnabled(boolean fallbackEnabled) {
        this.fallbackEnabled = fallbackEnabled;
        this.seatAvailabilityService.configureFallbackEnabled(fallbackEnabled);
        this.movieScheduleService.configureFallbackEnabled(fallbackEnabled);
    }

    public List<Movie> getMovies() {
        Map<String, Movie> catalog = effectiveCatalog();
        return movieScheduleService.applyOverrides(catalog).values().stream()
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
        Map<String, Movie> configuredCatalog = movieScheduleService.applyOverrides(catalog);
        Map<String, Movie> snapshot = new LinkedHashMap<>();
        for (String movieId : requestedIds) {
            Movie movie = configuredCatalog.get(movieId);
            if (movie != null) {
                snapshot.put(movieId, movie);
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    public Optional<Movie> getMovieWithAvailability(String movieId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, Movie> configuredCatalog = movieScheduleService.applyOverrides(catalog);
        return Optional.ofNullable(configuredCatalog.get(movieId))
                .map(this::enrichMovie);
    }

    public Optional<Movie> getMovieWithUpcomingShowtimes(String movieId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, Movie> configuredCatalog = movieScheduleService.applyOverrides(catalog);
        return Optional.ofNullable(configuredCatalog.get(movieId))
                .map(this::enrichMovieForCustomer);
    }

    public Optional<Showtime> getShowtime(String movieId, String showtimeId) {
        Map<String, Movie> catalog = effectiveCatalog();
        Map<String, Movie> configuredCatalog = movieScheduleService.applyOverrides(catalog);
        return Optional.ofNullable(configuredCatalog.get(movieId))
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
        return movieScheduleService.listConfiguredShowtimes(movie);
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
            movieScheduleService.assertMovieCanBeDisabled(safeMovieId);
        }

        boolean updated = false;
        boolean useFallback = jdbcTemplate == null;
        if (jdbcTemplate != null) {
            try {
                if (enabled) {
                    movieScheduleService.lockSchedule();
                }
                jdbcTemplate.update(
                        "INSERT INTO movie_catalog (movie_id, title, subtitle, poster_url, carousel_image_url, description, enabled, sort_order) " +
                                "VALUES (?, ?, ?, ?, ?, ?, ?, ?) " +
                                "ON DUPLICATE KEY UPDATE " +
                                "title = ?, subtitle = ?, poster_url = ?, carousel_image_url = ?, description = ?, " +
                                "enabled = ?, sort_order = ?",
                        safeMovieId,
                        safeTitle,
                        safeSubtitle,
                        safePosterUrl,
                        safeCarouselImageUrl,
                        safeDescription,
                        enabled ? 1 : 0,
                        safeSortOrder,
                        safeTitle,
                        safeSubtitle,
                        safePosterUrl,
                        safeCarouselImageUrl,
                        safeDescription,
                        enabled ? 1 : 0,
                        safeSortOrder);
                updated = true;
                if (enabled) {
                    movieScheduleService.assertActiveScheduleHasNoConflicts(getMovies());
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
            movieScheduleService.assertMovieCanBeDisabled(safeMovieId);
        } else if (jdbcTemplate != null) {
            movieScheduleService.lockScheduleAndMovie(safeMovieId, false);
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
                    movieScheduleService.assertActiveScheduleHasNoConflicts(getMovies());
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

        Showtime current = getShowtime(safeMovieId, safeShowtimeId).orElse(null);
        movieScheduleService.saveShowtimeOverride(
                safeMovieId,
                safeShowtimeId,
                safeStartTime,
                safeDuration,
                safeAuditorium,
                safeOperator,
                current,
                getMovies());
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
        movieScheduleService.disableShowtime(safeMovieId, safeShowtimeId, safeOperator);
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

        SeatLayout layout = seatAvailabilityService.getSeatLayout(
                movieId,
                showtimeId,
                resolveShowStartInstant(showtime));
        return new ShowtimeDetails(showtime, layout);
    }

    public LocalDate currentOperationalDate() {
        return bookingWindowService.currentOperationalDate();
    }

    // Resolve screening start instant for current operational day.
    // This keeps date calculation stable and avoids silently rolling a past showtime to tomorrow.
    public Instant resolveShowStartInstant(String movieId, String showtimeId) {
        Showtime showtime = getShowtime(movieId, showtimeId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Showtime not found for movie " + movieId + " and id " + showtimeId));

        return bookingWindowService.resolveShowStartInstant(showtime);
    }

    public Instant resolveShowStartInstant(Showtime showtime) {
        return bookingWindowService.resolveShowStartInstant(showtime);
    }

    public boolean isShowtimeOpenForPurchase(String movieId, String showtimeId) {
        try {
            return bookingWindowService.isShowtimeOpenForPurchase(getShowtime(movieId, showtimeId).orElse(null));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public boolean isBookingWindowOpenNow() {
        return bookingWindowService.isBookingWindowOpenNow();
    }

    public BookingWindowStatus getBookingWindowStatus() {
        BookingWindowService.BookingWindowState state = bookingWindowService.getBookingWindowStatus();
        return new BookingWindowStatus(
                state.bookingOpen(),
                state.warning(),
                state.now(),
                state.openTime(),
                state.closeTime(),
                state.message());
    }

    boolean isBookingWindowOpen(LocalTime now) {
        return bookingWindowService.isBookingWindowOpen(now);
    }

    boolean isBookingWarning(LocalTime now) {
        return bookingWindowService.isBookingWarning(now);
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

    static int operationalMinute(LocalTime start) {
        return BookingWindowService.operationalMinute(start);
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

    private record ShowtimeSeed(int sequence, String startTime, String auditorium) {
    }

}
