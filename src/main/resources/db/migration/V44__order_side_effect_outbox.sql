ALTER TABLE notifications
  ADD COLUMN event_key VARCHAR(160) NULL AFTER id,
  ADD UNIQUE KEY uk_notifications_event_key (event_key);

CREATE TABLE IF NOT EXISTS order_side_effect_outbox (
  id BIGINT NOT NULL AUTO_INCREMENT,
  event_key VARCHAR(160) NOT NULL,
  event_type VARCHAR(40) NOT NULL,
  member_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL,
  amount INT NOT NULL DEFAULT 0,
  event_detail VARCHAR(500) NULL DEFAULT NULL,
  happened_at TIMESTAMP NOT NULL,
  attempt_count INT NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  processed_at TIMESTAMP NULL DEFAULT NULL,
  last_error VARCHAR(1000) NULL DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_side_effect_event_key (event_key),
  KEY idx_order_side_effect_due (processed_at, next_attempt_at, id),
  KEY idx_order_side_effect_order (order_id, created_at),
  CONSTRAINT fk_order_side_effect_member FOREIGN KEY (member_id) REFERENCES members (id) ON DELETE CASCADE,
  CONSTRAINT fk_order_side_effect_order FOREIGN KEY (order_id) REFERENCES member_orders (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
