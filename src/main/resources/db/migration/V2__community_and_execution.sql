CREATE TABLE collections (
 id varchar(36) PRIMARY KEY, owner_id varchar(36) NOT NULL, slug varchar(80) NOT NULL UNIQUE,
 title varchar(160) NOT NULL, description varchar(4000) NOT NULL, status varchar(24) NOT NULL,
 created_at datetime(6) NOT NULL, FOREIGN KEY(owner_id) REFERENCES user_accounts(id)
);
CREATE TABLE collection_items (
 collection_id varchar(36) NOT NULL, version_id varchar(36) NOT NULL, position int NOT NULL,
 PRIMARY KEY(collection_id,version_id), FOREIGN KEY(collection_id) REFERENCES collections(id),
 FOREIGN KEY(version_id) REFERENCES benchmark_versions(id)
);
CREATE TABLE content_reports (
 id varchar(36) PRIMARY KEY, reporter_id varchar(36) NOT NULL, target_type varchar(24) NOT NULL,
 target_id varchar(36) NOT NULL, reason varchar(2000) NOT NULL, status varchar(24) NOT NULL,
 resolution varchar(2000), resolved_by varchar(36), created_at datetime(6) NOT NULL, resolved_at datetime(6),
 FOREIGN KEY(reporter_id) REFERENCES user_accounts(id), INDEX ix_report_status(status,created_at)
);
CREATE TABLE grader_configs (
 version_id varchar(36) PRIMARY KEY, kind varchar(32) NOT NULL, private_json longtext NOT NULL,
 public_json json NOT NULL, commitment varchar(64) NOT NULL,
 FOREIGN KEY(version_id) REFERENCES benchmark_versions(id)
);
CREATE TABLE workers (
 id varchar(36) PRIMARY KEY, name varchar(100) NOT NULL UNIQUE, token_hash varchar(64) NOT NULL UNIQUE,
 profile varchar(80) NOT NULL, enabled boolean NOT NULL, created_at datetime(6) NOT NULL, last_seen_at datetime(6)
);
CREATE TABLE execution_jobs (
 id varchar(36) PRIMARY KEY, submission_id varchar(36) NOT NULL, owner_id varchar(36) NOT NULL,
 version_id varchar(36) NOT NULL, kind varchar(32) NOT NULL, profile varchar(80) NOT NULL,
 status varchar(24) NOT NULL, attempt int NOT NULL, max_attempts int NOT NULL,
 worker_id varchar(36), lease_hash varchar(64), lease_until datetime(6),
 result_hash varchar(64), failure_code varchar(40), created_at datetime(6) NOT NULL, finished_at datetime(6),
 UNIQUE KEY uk_job_submission(submission_id,kind), INDEX ix_job_claim(status,profile,created_at),
 FOREIGN KEY(submission_id) REFERENCES submissions(id), FOREIGN KEY(version_id) REFERENCES benchmark_versions(id),
 FOREIGN KEY(owner_id) REFERENCES user_accounts(id), FOREIGN KEY(worker_id) REFERENCES workers(id),
 CONSTRAINT ck_job_status CHECK(status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','CANCELLED'))
);
CREATE TABLE execution_attempts (
 job_id varchar(36) NOT NULL, number int NOT NULL, worker_id varchar(36) NOT NULL,
 started_at datetime(6) NOT NULL, finished_at datetime(6), outcome varchar(40),
 PRIMARY KEY(job_id,number), FOREIGN KEY(job_id) REFERENCES execution_jobs(id)
);
CREATE TABLE research_evidence (
 id varchar(36) PRIMARY KEY, submission_id varchar(36) NOT NULL, author_id varchar(36) NOT NULL,
 track varchar(24) NOT NULL, claims_json json NOT NULL, sources_json json NOT NULL,
 content_hash varchar(64) NOT NULL, created_at datetime(6) NOT NULL,
 UNIQUE KEY uk_evidence_submission(submission_id), FOREIGN KEY(submission_id) REFERENCES submissions(id)
);
CREATE TABLE citation_checks (
 id varchar(36) PRIMARY KEY, evidence_id varchar(36) NOT NULL, source_id varchar(40) NOT NULL,
 reviewer_id varchar(36) NOT NULL, verdict varchar(24) NOT NULL, evidence varchar(4000) NOT NULL,
 supersedes_id varchar(36) UNIQUE, created_at datetime(6) NOT NULL,
 FOREIGN KEY(evidence_id) REFERENCES research_evidence(id), FOREIGN KEY(supersedes_id) REFERENCES citation_checks(id)
);
CREATE TABLE review_assignments (
 id varchar(36) PRIMARY KEY, submission_id varchar(36) NOT NULL, reviewer_id varchar(36) NOT NULL,
 assigned_by varchar(36) NOT NULL, status varchar(24) NOT NULL, due_at datetime(6) NOT NULL,
 created_at datetime(6) NOT NULL, UNIQUE KEY uk_assignment(submission_id,reviewer_id),
 FOREIGN KEY(submission_id) REFERENCES submissions(id), FOREIGN KEY(reviewer_id) REFERENCES user_accounts(id)
);
ALTER TABLE evaluations ADD COLUMN supersedes_id varchar(36) UNIQUE,
 ADD CONSTRAINT fk_evaluation_supersedes FOREIGN KEY(supersedes_id) REFERENCES evaluations(id);
CREATE TABLE model_catalog (
 id varchar(36) PRIMARY KEY, provider varchar(80) NOT NULL, model_key varchar(160) NOT NULL,
 display_name varchar(160) NOT NULL, revision varchar(160) NOT NULL, enabled boolean NOT NULL,
 created_at datetime(6) NOT NULL, UNIQUE KEY uk_model(provider,model_key,revision)
);
CREATE TABLE harness_catalog (
 id varchar(36) PRIMARY KEY, name varchar(100) NOT NULL, revision varchar(160) NOT NULL,
 configuration_json json NOT NULL, configuration_hash varchar(64) NOT NULL, created_at datetime(6) NOT NULL,
 UNIQUE KEY uk_harness(name,revision)
);
CREATE TABLE benchmark_suites (
 id varchar(36) PRIMARY KEY, slug varchar(80) NOT NULL, number varchar(40) NOT NULL,
 title varchar(160) NOT NULL, status varchar(24) NOT NULL, definition_json json NOT NULL,
 definition_hash varchar(64), created_at datetime(6) NOT NULL, UNIQUE KEY uk_suite(slug,number)
);
CREATE TABLE controlled_runs (
 id varchar(36) PRIMARY KEY, owner_id varchar(36) NOT NULL, suite_id varchar(36) NOT NULL,
 model_id varchar(36) NOT NULL, harness_id varchar(36) NOT NULL, status varchar(24) NOT NULL,
 idempotency_key varchar(80) NOT NULL, request_hash varchar(64) NOT NULL,
 created_at datetime(6) NOT NULL, finished_at datetime(6), UNIQUE KEY uk_controlled_idempotency(owner_id,idempotency_key),
 FOREIGN KEY(owner_id) REFERENCES user_accounts(id), FOREIGN KEY(suite_id) REFERENCES benchmark_suites(id),
 FOREIGN KEY(model_id) REFERENCES model_catalog(id), FOREIGN KEY(harness_id) REFERENCES harness_catalog(id)
);
CREATE TABLE controlled_run_items (
 id varchar(36) PRIMARY KEY, run_id varchar(36) NOT NULL, version_id varchar(36) NOT NULL,
 status varchar(24) NOT NULL, submission_id varchar(36), error_code varchar(40),
 input_tokens bigint, output_tokens bigint, provider_request_id varchar(200),
 started_at datetime(6), finished_at datetime(6), UNIQUE KEY uk_run_version(run_id,version_id),
 FOREIGN KEY(run_id) REFERENCES controlled_runs(id), FOREIGN KEY(version_id) REFERENCES benchmark_versions(id),
 FOREIGN KEY(submission_id) REFERENCES submissions(id)
);
ALTER TABLE submissions DROP CHECK ck_submission_provenance;
ALTER TABLE submissions DROP CHECK ck_submission_eligibility;
ALTER TABLE submissions ADD CONSTRAINT ck_submission_provenance CHECK(provenance IN ('SELF_REPORTED','PLATFORM_CONTROLLED'));
ALTER TABLE submissions ADD CONSTRAINT ck_submission_eligibility CHECK(leaderboard_eligibility IN ('COMMUNITY_ONLY','SUITE_CANDIDATE'));
