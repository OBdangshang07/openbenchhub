CREATE TABLE content_metrics (
  target_type varchar(16) NOT NULL, target_id varchar(80) NOT NULL,
  view_count bigint NOT NULL DEFAULT 0, like_count bigint NOT NULL DEFAULT 0,
  PRIMARY KEY(target_type,target_id),
  CONSTRAINT ck_metrics_nonnegative CHECK(view_count >= 0 AND like_count >= 0)
) ENGINE=InnoDB;
CREATE TABLE content_likes (
  target_type varchar(16) NOT NULL, target_id varchar(80) NOT NULL, user_id varchar(36) NOT NULL,
  created_at datetime(6) NOT NULL,
  PRIMARY KEY(target_type,target_id,user_id),
  FOREIGN KEY(target_type,target_id) REFERENCES content_metrics(target_type,target_id),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
CREATE TABLE content_views (
  target_type varchar(16) NOT NULL, target_id varchar(80) NOT NULL, viewer_hash char(64) NOT NULL,
  viewed_on date NOT NULL,
  PRIMARY KEY(target_type,target_id,viewer_hash,viewed_on),
  INDEX ix_content_views_day(viewed_on),
  FOREIGN KEY(target_type,target_id) REFERENCES content_metrics(target_type,target_id)
) ENGINE=InnoDB;
CREATE TABLE site_releases (
  version varchar(40) PRIMARY KEY, title varchar(160) NOT NULL,
  summary varchar(2000) NOT NULL, body text NOT NULL, published_at datetime(6) NOT NULL
) ENGINE=InnoDB;
ALTER TABLE notifications ADD COLUMN release_version varchar(40) NULL,
  ADD UNIQUE KEY uk_notice_release(user_id,release_version),
  ADD CONSTRAINT fk_notice_release FOREIGN KEY(release_version) REFERENCES site_releases(version);
