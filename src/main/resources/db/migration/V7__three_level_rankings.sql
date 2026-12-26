CREATE TABLE suite_owners (
 slug varchar(80) PRIMARY KEY, owner_id varchar(36),
 FOREIGN KEY(owner_id) REFERENCES user_accounts(id)
);
INSERT INTO suite_owners(slug,owner_id) SELECT DISTINCT slug,NULL FROM benchmark_suites;
ALTER TABLE benchmark_suites ADD COLUMN revision bigint NOT NULL DEFAULT 0,
 ADD COLUMN review_note varchar(2000) NOT NULL DEFAULT '';
CREATE INDEX ix_suite_status_created ON benchmark_suites(status,created_at);
CREATE TABLE ranking_pool (
 benchmark_id varchar(36) PRIMARY KEY, version_id varchar(36) NOT NULL UNIQUE,
 duplicate_group varchar(120) NOT NULL UNIQUE, note varchar(2000) NOT NULL,
 admitted_by varchar(36) NOT NULL, updated_at datetime(6) NOT NULL,
 FOREIGN KEY(benchmark_id) REFERENCES benchmarks(id), FOREIGN KEY(version_id) REFERENCES benchmark_versions(id),
 FOREIGN KEY(admitted_by) REFERENCES user_accounts(id)
);
CREATE TABLE ranking_snapshots (
 id varchar(36) PRIMARY KEY, title varchar(160) NOT NULL, created_at datetime(6) NOT NULL,
 created_by varchar(36) NOT NULL, definition_hash char(64) NOT NULL,
 definition_json json NOT NULL, community_json json NOT NULL, platform_json json NOT NULL,
 evidence_json json NOT NULL,
 FOREIGN KEY(created_by) REFERENCES user_accounts(id), INDEX ix_snapshot_created(created_at,id)
);
