CREATE TABLE image_uploads (
 id varchar(36) PRIMARY KEY, owner_id varchar(36) NOT NULL, purpose varchar(20) NOT NULL,
 idempotency_key varchar(80) NOT NULL, request_hash char(64) NOT NULL, files_json json NOT NULL,
 total_bytes bigint NOT NULL, reserved_bytes bigint NOT NULL, status varchar(20) NOT NULL,
 asset_id varchar(36) NULL, error_message varchar(2000) NULL,
 created_at datetime(6) NOT NULL, updated_at datetime(6) NOT NULL, expires_at datetime(6) NOT NULL,
 UNIQUE KEY image_upload_receipt(owner_id,idempotency_key), KEY image_upload_queue(status,updated_at),
 FOREIGN KEY(owner_id) REFERENCES user_accounts(id)
);
CREATE TABLE image_upload_parts (
 upload_id varchar(36) NOT NULL, file_index int NOT NULL, part_number int NOT NULL,
 size_bytes bigint NOT NULL, sha256 char(64) NOT NULL,
 PRIMARY KEY(upload_id,file_index,part_number), FOREIGN KEY(upload_id) REFERENCES image_uploads(id)
);
CREATE TABLE image_sets (
 asset_id varchar(36) PRIMARY KEY, manifest_json json NOT NULL, manifest_hash char(64) NOT NULL,
 image_count int NOT NULL, original_bytes bigint NOT NULL,
 FOREIGN KEY(asset_id) REFERENCES assets(id) ON DELETE CASCADE
);
