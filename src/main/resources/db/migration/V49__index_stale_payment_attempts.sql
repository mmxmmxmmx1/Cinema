ALTER TABLE payment_transactions
  ADD INDEX idx_payment_transactions_status_requested (status, requested_at);
