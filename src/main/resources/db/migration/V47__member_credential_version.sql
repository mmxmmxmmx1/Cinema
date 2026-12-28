ALTER TABLE members
  ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 0 AFTER password;
