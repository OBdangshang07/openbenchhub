-- Serialize successful admissions, including requests through different auth endpoints/instances.
CREATE TABLE registration_guard (
  id tinyint PRIMARY KEY
) ENGINE=InnoDB;
INSERT INTO registration_guard(id) VALUES (1);
CREATE TABLE registration_sources (
  user_id varchar(36) PRIMARY KEY,
  source_ip varchar(64) NOT NULL,
  created_at datetime(6) NOT NULL,
  INDEX ix_registration_source_time(source_ip,created_at),
  INDEX ix_registration_time(created_at),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
