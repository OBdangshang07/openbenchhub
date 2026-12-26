ALTER TABLE submissions ADD COLUMN owner_hidden BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE submissions ADD COLUMN model_association_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE submissions DROP CHECK ck_submission_status;
ALTER TABLE submissions ADD CONSTRAINT ck_submission_status CHECK (status IN ('DRAFT','SEALED','HIDDEN','OWNER_HIDDEN','DELETED'));
