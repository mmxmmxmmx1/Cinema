CREATE TABLE IF NOT EXISTS member_screening_quota_slots (
  member_id BIGINT NOT NULL,
  movie_id VARCHAR(50) NOT NULL,
  showtime_id VARCHAR(50) NOT NULL,
  show_start_at DATETIME NOT NULL,
  slot_no TINYINT NOT NULL,
  order_id BIGINT NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (member_id, movie_id, showtime_id, show_start_at, slot_no),
  KEY idx_member_screening_quota_order (order_id),
  KEY idx_member_screening_quota_show_start (show_start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO member_screening_quota_slots
  (member_id, movie_id, showtime_id, show_start_at, slot_no, order_id)
SELECT ranked.member_id,
       ranked.movie_id,
       ranked.showtime_id,
       ranked.show_start_at,
       ranked.slot_no,
       ranked.order_id
FROM (
  SELECT mt.member_id,
         mt.movie_id,
         mt.showtime_id,
         mt.show_start_at,
         mt.order_id,
         ROW_NUMBER() OVER (
           PARTITION BY mt.member_id, mt.movie_id, mt.showtime_id, mt.show_start_at
           ORDER BY mt.order_id ASC, mt.seat_id ASC
         ) AS slot_no
  FROM member_tickets mt
  JOIN member_orders mo ON mo.id = mt.order_id
  WHERE mo.status IN ('PENDING', 'FAILED', 'PAID')
) ranked
WHERE ranked.slot_no <= 4;
