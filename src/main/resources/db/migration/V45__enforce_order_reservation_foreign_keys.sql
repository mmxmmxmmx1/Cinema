CREATE TEMPORARY TABLE v45_order_link_integrity_guard (
  ticket_links_valid TINYINT NOT NULL,
  quota_links_valid TINYINT NOT NULL,
  CONSTRAINT ck_v45_ticket_order_owner CHECK (ticket_links_valid = 1),
  CONSTRAINT ck_v45_quota_order_owner CHECK (quota_links_valid = 1)
);

INSERT INTO v45_order_link_integrity_guard (ticket_links_valid, quota_links_valid)
SELECT
  CASE WHEN EXISTS (
    SELECT 1
    FROM member_tickets mt
    LEFT JOIN member_orders mo
      ON mo.id = mt.order_id AND mo.member_id = mt.member_id
    WHERE mt.order_id IS NOT NULL AND mo.id IS NULL
  ) THEN 0 ELSE 1 END,
  CASE WHEN EXISTS (
    SELECT 1
    FROM member_screening_quota_slots qs
    LEFT JOIN member_orders mo
      ON mo.id = qs.order_id AND mo.member_id = qs.member_id
    WHERE mo.id IS NULL
  ) THEN 0 ELSE 1 END;

DROP TEMPORARY TABLE v45_order_link_integrity_guard;

ALTER TABLE member_orders
  ADD UNIQUE KEY uk_member_orders_id_member (id, member_id);

ALTER TABLE member_tickets
  DROP INDEX idx_member_tickets_order,
  ADD KEY idx_member_tickets_order_member (order_id, member_id),
  ADD CONSTRAINT fk_member_tickets_order_member
    FOREIGN KEY (order_id, member_id)
    REFERENCES member_orders (id, member_id)
    ON DELETE CASCADE;

ALTER TABLE member_screening_quota_slots
  DROP INDEX idx_member_screening_quota_order,
  ADD KEY idx_screening_quota_order_member (order_id, member_id),
  ADD CONSTRAINT fk_screening_quota_order_member
    FOREIGN KEY (order_id, member_id)
    REFERENCES member_orders (id, member_id)
    ON DELETE CASCADE;
