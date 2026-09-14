CREATE TABLE user_accounts (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  login varchar(64) NOT NULL UNIQUE, password_hash varchar(100) NOT NULL,
  role varchar(16) NOT NULL, disabled boolean NOT NULL,
  CONSTRAINT ck_user_role CHECK (role IN ('USER','ADMIN'))
) ENGINE=InnoDB;
CREATE TABLE auth_tokens (
  token_hash varchar(64) PRIMARY KEY, user_id varchar(36) NOT NULL,
  expires_at datetime(6) NOT NULL, INDEX ix_token_expiry(expires_at),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
CREATE TABLE benchmarks (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  owner_id varchar(36) NOT NULL, slug varchar(80) NOT NULL UNIQUE, active boolean NOT NULL,
  FOREIGN KEY(owner_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
CREATE TABLE benchmark_versions (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  benchmark_id varchar(36) NOT NULL, number varchar(40) NOT NULL,
  status varchar(24) NOT NULL, title varchar(160) NOT NULL,
  category varchar(24) NOT NULL, kind varchar(24) NOT NULL, spec_json json NOT NULL,
  manifest_json longtext, manifest_hash varchar(64), answer_key_json longtext, evaluator_hash varchar(64),
  review_note varchar(2000) NOT NULL, published_at datetime(6), revision bigint NOT NULL,
  UNIQUE KEY uk_benchmark_version(benchmark_id,number),
  INDEX ix_version_catalog(status,category,published_at),
  FOREIGN KEY(benchmark_id) REFERENCES benchmarks(id),
  CONSTRAINT ck_version_status CHECK (status IN ('DRAFT','IN_REVIEW','REJECTED','PUBLISHED','WITHDRAWN'))
) ENGINE=InnoDB;
CREATE TABLE assets (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  owner_id varchar(36) NOT NULL, filename varchar(160) NOT NULL,
  media_type varchar(100) NOT NULL, sha256 varchar(64) NOT NULL,
  size_bytes bigint NOT NULL, purpose varchar(20) NOT NULL, static_site boolean NOT NULL,
  FOREIGN KEY(owner_id) REFERENCES user_accounts(id),
  CONSTRAINT ck_asset_purpose CHECK (purpose IN ('RESOURCE','SUBMISSION'))
) ENGINE=InnoDB;
CREATE TABLE submissions (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  version_id varchar(36) NOT NULL, owner_id varchar(36) NOT NULL,
  status varchar(24) NOT NULL, idempotency_key varchar(80) NOT NULL, request_hash varchar(64) NOT NULL,
  content_hash varchar(64), run_config_json json NOT NULL,
  provenance varchar(24) NOT NULL, leaderboard_eligibility varchar(24) NOT NULL,
  text_content longtext, asset_id varchar(36), sealed_at datetime(6),
  moderation_note varchar(2000) NOT NULL, revision bigint NOT NULL,
  UNIQUE KEY uk_submission_idempotency(owner_id,idempotency_key),
  INDEX ix_submission_version_status(version_id,status,sealed_at),
  FOREIGN KEY(version_id) REFERENCES benchmark_versions(id),
  FOREIGN KEY(owner_id) REFERENCES user_accounts(id),
  FOREIGN KEY(asset_id) REFERENCES assets(id),
  CONSTRAINT ck_submission_status CHECK (status IN ('DRAFT','SEALED','HIDDEN')),
  CONSTRAINT ck_submission_provenance CHECK (provenance = 'SELF_REPORTED'),
  CONSTRAINT ck_submission_eligibility CHECK (leaderboard_eligibility = 'COMMUNITY_ONLY')
) ENGINE=InnoDB;
CREATE TABLE evaluations (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  submission_id varchar(36) NOT NULL, version_id varchar(36) NOT NULL,
  evaluator_id varchar(36) NOT NULL, method varchar(32) NOT NULL,
  rubric_hash varchar(64) NOT NULL, status varchar(24) NOT NULL,
  score decimal(10,4), details_json json NOT NULL,
  UNIQUE KEY uk_evaluation_once(submission_id,evaluator_id,method,rubric_hash),
  FOREIGN KEY(submission_id) REFERENCES submissions(id),
  FOREIGN KEY(version_id) REFERENCES benchmark_versions(id)
) ENGINE=InnoDB;
CREATE TABLE blind_pairs (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  user_id varchar(36) NOT NULL, version_id varchar(36) NOT NULL,
  left_id varchar(36) NOT NULL, right_id varchar(36) NOT NULL,
  pair_key varchar(73) NOT NULL, expires_at datetime(6) NOT NULL,
  choice varchar(24), voted_at datetime(6), revision bigint NOT NULL,
  UNIQUE KEY uk_pair_user_version(user_id,version_id,pair_key),
  INDEX ix_pair_version_vote(version_id,voted_at),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id),
  FOREIGN KEY(version_id) REFERENCES benchmark_versions(id),
  FOREIGN KEY(left_id) REFERENCES submissions(id), FOREIGN KEY(right_id) REFERENCES submissions(id),
  CONSTRAINT ck_pair_choice CHECK (choice IS NULL OR choice IN ('LEFT','RIGHT','TIE','ABSTAIN'))
) ENGINE=InnoDB;
CREATE TABLE bookmarks (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  user_id varchar(36) NOT NULL, benchmark_id varchar(36) NOT NULL,
  UNIQUE KEY uk_bookmark(user_id,benchmark_id),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id), FOREIGN KEY(benchmark_id) REFERENCES benchmarks(id)
) ENGINE=InnoDB;
CREATE TABLE audit_events (
  id varchar(36) PRIMARY KEY, created_at datetime(6) NOT NULL,
  actor_id varchar(36) NOT NULL, action varchar(80) NOT NULL,
  subject_id varchar(36) NOT NULL, note varchar(2000) NOT NULL,
  INDEX ix_audit_subject(subject_id,created_at),
  FOREIGN KEY(actor_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
