INSERT INTO member_point_balance (member_id, points_balance)
SELECT
  m.id,
  COALESCE(SUM(l.points_delta), 0)
FROM members m
LEFT JOIN member_point_ledger l ON l.member_id = m.id
GROUP BY m.id
ON DUPLICATE KEY UPDATE
  points_balance = VALUES(points_balance),
  updated_at = CURRENT_TIMESTAMP;
