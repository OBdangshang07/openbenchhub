ALTER TABLE mail_send_guard ADD day_id bigint NOT NULL DEFAULT 0,
 ADD queued int NOT NULL DEFAULT 0;
UPDATE mail_send_guard SET day_id=floor(unix_timestamp()/86400),
 queued=(SELECT count(*) FROM mail_outbox WHERE created_at>=utc_date()) WHERE id=1;
