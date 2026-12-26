ALTER TABLE assets ADD storage_bytes bigint NULL;
CREATE TABLE asset_cleanup (asset_id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL) ENGINE=InnoDB;
CREATE TABLE notifications (
 id varchar(36) PRIMARY KEY, user_id varchar(36) NOT NULL,
 title varchar(160) NOT NULL, message varchar(1000) NOT NULL, href varchar(250) NOT NULL,
 created_at datetime(6) NOT NULL, read_at datetime(6),
 INDEX ix_notification_owner(user_id,created_at), INDEX ix_notification_unread(user_id,read_at),
 FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
CREATE TABLE mail_outbox (
 id varchar(36) PRIMARY KEY, payload longtext NOT NULL, created_at datetime(6) NOT NULL,
 next_attempt_at datetime(6) NOT NULL, expires_at datetime(6) NOT NULL,
 attempts int NOT NULL DEFAULT 0, status varchar(16) NOT NULL,
 INDEX ix_mail_pending(status,next_attempt_at)
) ENGINE=InnoDB;
ALTER TABLE user_accounts ADD email varchar(254) NULL, ADD UNIQUE KEY uk_verified_email(email);
CREATE TABLE email_tokens (
 token_hash varchar(64) PRIMARY KEY, user_id varchar(36) NOT NULL,
 purpose varchar(10) NOT NULL, email varchar(254) NOT NULL,
 password_stamp varchar(64) NOT NULL, expires_at datetime(6) NOT NULL,
 INDEX ix_email_token_user(user_id,purpose), FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
