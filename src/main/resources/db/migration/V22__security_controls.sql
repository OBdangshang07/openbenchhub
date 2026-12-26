ALTER TABLE user_accounts
  ADD COLUMN trust_level varchar(16) NOT NULL DEFAULT 'NEW',
  ADD COLUMN votes_excluded boolean NOT NULL DEFAULT false;
-- Preserve the moderation outcome when a suspended account is later enabled.
UPDATE user_accounts SET votes_excluded=true WHERE disabled=true;
CREATE TABLE security_operation_usage (
  id varchar(36) PRIMARY KEY,
  user_id varchar(36) NOT NULL,
  operation varchar(32) NOT NULL,
  units bigint NOT NULL,
  created_at datetime(6) NOT NULL,
  INDEX ix_security_usage(user_id,operation,created_at),
  INDEX ix_security_usage_retention(created_at),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
CREATE TABLE challenge_tokens (
  token_hash varchar(64) PRIMARY KEY,
  expires_at datetime(6) NOT NULL,
  INDEX ix_challenge_expiry(expires_at)
) ENGINE=InnoDB;
CREATE TABLE admin_stepups (
  token_hash varchar(64) PRIMARY KEY,
  user_id varchar(36) NOT NULL,
  expires_at datetime(6) NOT NULL,
  INDEX ix_stepup_expiry(expires_at),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
