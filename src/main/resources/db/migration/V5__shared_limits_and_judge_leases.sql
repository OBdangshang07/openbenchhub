CREATE TABLE request_limits (
 key_hash varchar(64) NOT NULL, window_id bigint NOT NULL, hits int NOT NULL,
 PRIMARY KEY(key_hash,window_id), INDEX ix_limit_window(window_id)
);
ALTER TABLE auxiliary_judgements ADD COLUMN started_at datetime(6);
