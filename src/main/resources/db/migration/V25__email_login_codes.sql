CREATE TABLE email_login_codes (
 email_hash varchar(64) PRIMARY KEY, user_id varchar(36) NULL,
 nonce varchar(64) NOT NULL, code_hash varchar(64) NOT NULL,
 password_stamp varchar(64) NULL, expires_at datetime(6) NOT NULL,
 next_send_at datetime(6) NOT NULL, attempts int NOT NULL DEFAULT 0,
 INDEX ix_email_code_expiry(expires_at),
 FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
CREATE TABLE daily_request_limits (
 key_hash varchar(64) NOT NULL, day_id bigint NOT NULL, hits int NOT NULL,
 PRIMARY KEY(key_hash,day_id)
) ENGINE=InnoDB;
CREATE TABLE mail_send_guard (id int PRIMARY KEY) ENGINE=InnoDB;
INSERT INTO mail_send_guard VALUES (1);
CREATE INDEX ix_mail_created ON mail_outbox(created_at);
