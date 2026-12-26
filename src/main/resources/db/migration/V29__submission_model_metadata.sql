CREATE TABLE submission_model_metadata (
 submission_id varchar(36) PRIMARY KEY,
 model_name varchar(160), reasoning_effort varchar(80),
 model_status varchar(24) NOT NULL, reasoning_status varchar(24) NOT NULL,
 model_source varchar(24) NOT NULL, reasoning_source varchar(24) NOT NULL,
 associate_model boolean NOT NULL, revision bigint NOT NULL,
 updated_at datetime(6) NOT NULL,
 FOREIGN KEY(submission_id) REFERENCES submissions(id),
 CONSTRAINT ck_metadata_model CHECK(model_status IN ('PENDING','CONFIRMED','UNKNOWN')),
 CONSTRAINT ck_metadata_reasoning CHECK(reasoning_status IN ('PENDING','CONFIRMED','UNKNOWN','NOT_OFFERED'))
) ENGINE=InnoDB;

CREATE TABLE submission_metadata_events (
 id varchar(36) PRIMARY KEY, submission_id varchar(36) NOT NULL,
 revision bigint NOT NULL, actor_id varchar(36) NOT NULL,
 before_json json NOT NULL, after_json json NOT NULL,
 note varchar(1000) NOT NULL, created_at datetime(6) NOT NULL,
 UNIQUE KEY uk_metadata_revision(submission_id,revision),
 FOREIGN KEY(submission_id) REFERENCES submissions(id),
 FOREIGN KEY(actor_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;

-- Read projections use the effective declaration. Sealed run_config_json stays the original evidence.
CREATE ALGORITHM=MERGE VIEW effective_submissions AS
 SELECT s.id,s.created_at,s.version_id,s.owner_id,s.status,s.idempotency_key,s.request_hash,
 s.content_hash,
 CASE WHEN m.submission_id IS NULL THEN s.run_config_json
 ELSE JSON_SET(s.run_config_json,
   '$.model',CASE WHEN a.basis='ADMIN_CORRECTION' THEN i.display_name ELSE m.model_name END,
   '$.reasoningEffort',m.reasoning_effort) END AS run_config_json,
 s.provenance,s.leaderboard_eligibility,s.text_content,s.asset_id,s.sealed_at,s.moderation_note,
 s.revision,s.preview_entrypoint,s.owner_hidden,
 COALESCE(m.associate_model,s.model_association_enabled) AS model_association_enabled,
 (COALESCE(a.basis='ADMIN_CORRECTION',FALSE) OR m.submission_id IS NULL OR
   (m.model_status='CONFIRMED' AND m.associate_model AND m.model_name IS NOT NULL)) AS model_rank_eligible,
 (m.model_status='PENDING' OR m.reasoning_status='PENDING') AS metadata_pending
 FROM submissions s
 LEFT JOIN submission_model_metadata m ON m.submission_id=s.id
 LEFT JOIN submission_model_assignments a ON a.submission_id=s.id
 LEFT JOIN model_identities i ON i.id=a.model_identity_id;
