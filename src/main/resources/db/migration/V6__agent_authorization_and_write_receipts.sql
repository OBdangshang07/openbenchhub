CREATE TABLE agent_grants (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL,
  token_hash CHAR(64) NOT NULL UNIQUE,
  client_name VARCHAR(80) NOT NULL,
  scopes VARCHAR(160) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  revoked_at DATETIME(6) NULL,
  FOREIGN KEY (owner_id) REFERENCES user_accounts(id),
  INDEX agent_grants_owner (owner_id, created_at)
);
CREATE TABLE agent_device_authorizations (
  id VARCHAR(36) PRIMARY KEY,
  device_hash CHAR(64) NOT NULL UNIQUE,
  user_code_hash CHAR(64) NOT NULL UNIQUE,
  client_name VARCHAR(80) NOT NULL,
  requested_scopes VARCHAR(160) NOT NULL,
  approved_scopes VARCHAR(160) NULL,
  status VARCHAR(16) NOT NULL,
  owner_id VARCHAR(36) NULL,
  grant_id VARCHAR(36) NULL,
  created_at DATETIME(6) NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  last_polled_at DATETIME(6) NULL,
  token_hours INT NOT NULL,
  FOREIGN KEY (owner_id) REFERENCES user_accounts(id),
  FOREIGN KEY (grant_id) REFERENCES agent_grants(id),
  INDEX device_expiry (expires_at),
  INDEX device_owner (owner_id, status)
);
CREATE TABLE api_write_receipts (
  owner_id VARCHAR(36) NOT NULL,
  key_hash CHAR(64) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  target_id VARCHAR(36) NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (owner_id, key_hash),
  FOREIGN KEY (owner_id) REFERENCES user_accounts(id)
);
