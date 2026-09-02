CREATE TABLE IF NOT EXISTS api_rate_limit_buckets (
  action VARCHAR(120) NOT NULL,
  subject VARCHAR(255) NOT NULL,
  window_seconds BIGINT NOT NULL,
  window_started_at DATETIME(6) NOT NULL,
  request_count BIGINT NOT NULL DEFAULT 0,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (action, subject, window_seconds),
  KEY idx_api_rate_limit_buckets_updated_at (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
