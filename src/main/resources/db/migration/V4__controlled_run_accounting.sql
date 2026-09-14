ALTER TABLE controlled_run_items ADD COLUMN reserved_tokens bigint NOT NULL DEFAULT 0;
CREATE TABLE auxiliary_judgements (
 id varchar(36) PRIMARY KEY, submission_id varchar(36) NOT NULL, requested_by varchar(36) NOT NULL,
 model_id varchar(36) NOT NULL, status varchar(24) NOT NULL, content longtext, error_code varchar(40),
 input_tokens bigint, output_tokens bigint, created_at datetime(6) NOT NULL, finished_at datetime(6),
 FOREIGN KEY(submission_id) REFERENCES submissions(id), FOREIGN KEY(model_id) REFERENCES model_catalog(id)
);
