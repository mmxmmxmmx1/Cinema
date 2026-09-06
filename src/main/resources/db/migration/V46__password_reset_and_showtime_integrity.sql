-- Do not rewrite a seeded schedule while a future booking still depends on it.
CREATE TEMPORARY TABLE v46_schedule_cutover_guard (
  safe_to_rewrite TINYINT NOT NULL,
  CONSTRAINT ck_v46_schedule_cutover_safe CHECK (safe_to_rewrite = 1)
);

INSERT INTO v46_schedule_cutover_guard (safe_to_rewrite)
SELECT CASE WHEN EXISTS (
  SELECT 1
  FROM member_orders mo
  WHERE mo.movie_id IN ('mv-01', 'mv-02', 'mv-03', 'mv-04', 'mv-05',
                        'mv-06', 'mv-07', 'mv-08', 'mv-09', 'mv-10')
    AND mo.status IN ('PENDING', 'FAILED', 'PAID')
    AND (mo.show_start_at IS NULL
         OR mo.show_start_at > DATE_ADD(UTC_TIMESTAMP(), INTERVAL 8 HOUR))
) OR EXISTS (
  SELECT 1
  FROM member_tickets mt
  WHERE mt.movie_id IN ('mv-01', 'mv-02', 'mv-03', 'mv-04', 'mv-05',
                        'mv-06', 'mv-07', 'mv-08', 'mv-09', 'mv-10')
    AND mt.show_start_at > DATE_ADD(UTC_TIMESTAMP(), INTERVAL 8 HOUR)
) THEN 0 ELSE 1 END;

DROP TEMPORARY TABLE v46_schedule_cutover_guard;

-- Existing reset links are intentionally invalidated once while moving to hashed token storage.
UPDATE member_password_reset_tokens
SET token = SHA2(token, 256)
WHERE CHAR_LENGTH(token) <> 64
   OR token NOT REGEXP '^[0-9a-fA-F]{64}$';

-- Serialize schedule mutations across movies; order creation still shares the target movie row lock.
CREATE TABLE IF NOT EXISTS cinema_schedule_lock (
  lock_id TINYINT NOT NULL,
  PRIMARY KEY (lock_id),
  CONSTRAINT ck_cinema_schedule_lock_singleton CHECK (lock_id = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO cinema_schedule_lock (lock_id) VALUES (1);

-- Seat identity follows the same (movie_id, showtime_id) composite identity used by showtimes.
ALTER TABLE member_tickets
  DROP INDEX uk_member_tickets_showstart_showtime_seat,
  DROP INDEX idx_member_tickets_showstart_showtime,
  ADD UNIQUE KEY uk_member_tickets_movie_showstart_showtime_seat
    (movie_id, show_start_at, showtime_id, seat_id),
  ADD KEY idx_member_tickets_movie_showstart_showtime
    (movie_id, show_start_at, showtime_id);

-- Replace the old overlapping demo timetable with one feasible schedule for three auditoriums.
CREATE TEMPORARY TABLE v46_default_movie_schedule (
  movie_id VARCHAR(50) NOT NULL,
  showtime_id VARCHAR(50) NOT NULL,
  start_time VARCHAR(5) NOT NULL,
  duration_minutes INT NOT NULL,
  auditorium VARCHAR(100) NOT NULL,
  sort_order INT NOT NULL,
  PRIMARY KEY (movie_id, showtime_id)
);

INSERT INTO v46_default_movie_schedule
  (movie_id, showtime_id, start_time, duration_minutes, auditorium, sort_order)
VALUES
  ('mv-02', 'mv-02-st1', '08:50', 180, '1號廳', 10),
  ('mv-05', 'mv-05-st1', '12:10', 114, '1號廳', 10),
  ('mv-03', 'mv-03-st1', '14:25', 140, '1號廳', 10),
  ('mv-06', 'mv-06-st1', '17:05', 163, '1號廳', 10),
  ('mv-01', 'mv-01-st1', '20:10', 166, '1號廳', 10),
  ('mv-07', 'mv-07-st1', '23:15', 169, '1號廳', 10),
  ('mv-10', 'mv-10-st2', '08:40', 161, '2號廳', 10),
  ('mv-02', 'mv-02-st2', '11:45', 180, '2號廳', 20),
  ('mv-08', 'mv-08-st2', '15:05', 176, '2號廳', 10),
  ('mv-02', 'mv-02-st4', '18:25', 180, '2號廳', 40),
  ('mv-04', 'mv-04-st2', '21:45', 150, '2號廳', 10),
  ('mv-09', 'mv-09-st3', '09:00', 192, '3號廳', 10),
  ('mv-02', 'mv-02-st3', '12:35', 180, '3號廳', 30),
  ('mv-07', 'mv-07-st3', '16:00', 169, '3號廳', 20),
  ('mv-10', 'mv-10-st3', '19:10', 161, '3號廳', 20),
  ('mv-02', 'mv-02-st5', '22:15', 180, '3號廳', 50);

UPDATE movie_showtimes ms
LEFT JOIN v46_default_movie_schedule desired
  ON desired.movie_id = ms.movie_id
 AND desired.showtime_id = ms.showtime_id
SET ms.start_time = COALESCE(desired.start_time, ms.start_time),
    ms.duration_minutes = COALESCE(desired.duration_minutes, ms.duration_minutes),
    ms.auditorium = COALESCE(desired.auditorium, ms.auditorium),
    ms.sort_order = COALESCE(desired.sort_order, ms.sort_order),
    ms.enabled = CASE WHEN desired.movie_id IS NULL THEN 0 ELSE 1 END
WHERE ms.movie_id IN ('mv-01', 'mv-02', 'mv-03', 'mv-04', 'mv-05',
                      'mv-06', 'mv-07', 'mv-08', 'mv-09', 'mv-10');

UPDATE showtime_overrides so
LEFT JOIN v46_default_movie_schedule desired
  ON desired.movie_id = so.movie_id
 AND desired.showtime_id = so.showtime_id
SET so.start_time = COALESCE(desired.start_time, so.start_time),
    so.duration_minutes = COALESCE(desired.duration_minutes, so.duration_minutes),
    so.auditorium = COALESCE(desired.auditorium, so.auditorium),
    so.enabled = CASE WHEN desired.movie_id IS NULL THEN 0 ELSE 1 END
WHERE so.movie_id IN ('mv-01', 'mv-02', 'mv-03', 'mv-04', 'mv-05',
                      'mv-06', 'mv-07', 'mv-08', 'mv-09', 'mv-10');

DROP TEMPORARY TABLE v46_default_movie_schedule;
