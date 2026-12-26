ALTER TABLE submissions ADD COLUMN preview_entrypoint VARCHAR(180) NULL;
ALTER TABLE submissions DROP CHECK ck_submission_status;
ALTER TABLE submissions ADD CONSTRAINT ck_submission_status CHECK (status IN ('DRAFT','SEALED','HIDDEN','DELETED'));
CREATE TABLE draft_preview_sessions (
 token_hash CHAR(64) PRIMARY KEY,
 submission_id CHAR(36) NOT NULL,
 revision BIGINT NOT NULL,
 entrypoint VARCHAR(180) NOT NULL,
 expires_at TIMESTAMP(6) NOT NULL,
 INDEX draft_preview_expiry (expires_at)
);
