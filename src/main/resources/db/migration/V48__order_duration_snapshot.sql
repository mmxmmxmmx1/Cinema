ALTER TABLE member_orders
  ADD COLUMN duration_minutes INT NULL AFTER show_start_at;

UPDATE member_orders mo
LEFT JOIN showtime_overrides so
  ON so.movie_id = mo.movie_id
 AND so.showtime_id = mo.showtime_id
 AND so.enabled = 1
LEFT JOIN movie_showtimes ms
  ON ms.movie_id = mo.movie_id
 AND ms.showtime_id = mo.showtime_id
 AND ms.enabled = 1
SET mo.duration_minutes = COALESCE(so.duration_minutes, ms.duration_minutes, 0)
WHERE mo.duration_minutes IS NULL;

ALTER TABLE member_orders
  MODIFY COLUMN duration_minutes INT NOT NULL DEFAULT 0;
