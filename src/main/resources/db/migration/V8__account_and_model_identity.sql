ALTER TABLE user_accounts ADD COLUMN display_name varchar(160) NOT NULL DEFAULT '';
UPDATE user_accounts SET display_name=login;

CREATE TABLE model_identity_registry (
 id int PRIMARY KEY, revision bigint NOT NULL
);
INSERT INTO model_identity_registry VALUES (1,0);
CREATE TABLE model_identities (
 id varchar(36) PRIMARY KEY, display_name varchar(160) NOT NULL,
 manufacturer varchar(100) NOT NULL, revision varchar(160) NOT NULL, variant varchar(160) NOT NULL,
 description varchar(4000) NOT NULL, source_url varchar(2000),
 status varchar(16) NOT NULL, canonical_id varchar(36), pending_key char(64) UNIQUE,
 created_at datetime(6) NOT NULL, updated_at datetime(6) NOT NULL,
 FOREIGN KEY(canonical_id) REFERENCES model_identities(id), INDEX ix_identity_status(status,display_name,id)
);
CREATE TABLE model_aliases (
 id varchar(36) PRIMARY KEY, model_identity_id varchar(36) NOT NULL,
 alias varchar(160) NOT NULL, normalized_key varchar(320) COLLATE utf8mb4_bin NOT NULL,
 namespace varchar(100) COLLATE utf8mb4_bin NOT NULL, status varchar(16) NOT NULL,
 created_at datetime(6) NOT NULL, FOREIGN KEY(model_identity_id) REFERENCES model_identities(id),
 UNIQUE KEY uq_alias(model_identity_id,normalized_key,namespace), INDEX ix_alias_lookup(normalized_key,namespace,status)
);
CREATE TABLE submission_model_assignments (
 submission_id varchar(36) PRIMARY KEY, model_identity_id varchar(36) NOT NULL,
 basis varchar(32) NOT NULL, updated_at datetime(6) NOT NULL,
 FOREIGN KEY(submission_id) REFERENCES submissions(id), FOREIGN KEY(model_identity_id) REFERENCES model_identities(id),
 INDEX ix_assignment_model(model_identity_id,submission_id)
);
ALTER TABLE model_catalog ADD COLUMN model_identity_id varchar(36),
 ADD FOREIGN KEY(model_identity_id) REFERENCES model_identities(id);
CREATE TABLE model_identity_events (
 id varchar(36) PRIMARY KEY, revision bigint NOT NULL, created_at datetime(6) NOT NULL,
 actor_id varchar(36) NOT NULL, action varchar(40) NOT NULL, subject_id varchar(36) NOT NULL,
 details_json json NOT NULL, note varchar(2000) NOT NULL,
 INDEX ix_identity_event(subject_id,created_at), FOREIGN KEY(actor_id) REFERENCES user_accounts(id)
);
CREATE TABLE ranking_identity_corrections (
 id varchar(36) PRIMARY KEY, snapshot_id varchar(36) NOT NULL, event_id varchar(36) NOT NULL,
 created_at datetime(6) NOT NULL, reason varchar(500) NOT NULL,
 FOREIGN KEY(snapshot_id) REFERENCES ranking_snapshots(id), FOREIGN KEY(event_id) REFERENCES model_identity_events(id)
);
