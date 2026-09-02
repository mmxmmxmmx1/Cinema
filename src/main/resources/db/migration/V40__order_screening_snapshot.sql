ALTER TABLE member_orders
  ADD COLUMN show_date DATE NULL AFTER showtime_id,
  ADD COLUMN show_start_at DATETIME NULL AFTER show_date,
  ADD KEY idx_member_orders_show_start (show_start_at, showtime_id);

UPDATE member_orders mo
JOIN (
  SELECT order_id, MIN(show_date) AS show_date, MIN(show_start_at) AS show_start_at
  FROM member_tickets
  WHERE order_id IS NOT NULL
  GROUP BY order_id
) snapshot ON snapshot.order_id = mo.id
SET mo.show_date = snapshot.show_date,
    mo.show_start_at = snapshot.show_start_at
WHERE mo.show_date IS NULL OR mo.show_start_at IS NULL;
