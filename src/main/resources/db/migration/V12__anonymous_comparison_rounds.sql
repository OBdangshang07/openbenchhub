CREATE TABLE comparison_rounds (
  id varchar(36) PRIMARY KEY,
  user_id varchar(36) NOT NULL,
  version_id varchar(36) NOT NULL,
  mode varchar(16) NOT NULL,
  status varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_at datetime(6) NOT NULL,
  revealed_at datetime(6),
  FOREIGN KEY (user_id) REFERENCES user_accounts(id),
  FOREIGN KEY (version_id) REFERENCES benchmark_versions(id),
  INDEX ix_round_resume(user_id, version_id, mode, status),
  CONSTRAINT ck_round_mode CHECK (mode IN ('ANONYMOUS','COMMUNITY')),
  CONSTRAINT ck_round_status CHECK (status IN ('ACTIVE','REVEALED'))
) ENGINE=InnoDB;

ALTER TABLE blind_pairs
  ADD COLUMN round_id varchar(36),
  ADD COLUMN round_position int,
  ADD CONSTRAINT fk_pair_round FOREIGN KEY (round_id) REFERENCES comparison_rounds(id),
  ADD UNIQUE KEY uk_round_position(round_id, round_position);

CREATE TABLE comparison_exposures (
  user_id varchar(36) NOT NULL,
  artifact_key varchar(69) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  source varchar(24) NOT NULL,
  created_at datetime(6) NOT NULL,
  PRIMARY KEY(user_id, artifact_key),
  FOREIGN KEY(user_id) REFERENCES user_accounts(id)
) ENGINE=InnoDB;

-- Old vote responses included public submission IDs. Preserve those votes and
-- conservatively treat their identities as already exposed to that voter.
INSERT IGNORE INTO comparison_exposures(user_id, artifact_key, source, created_at)
SELECT p.user_id, CASE WHEN s.asset_id IS NOT NULL THEN CONCAT('file:', a.sha256)
  ELSE CONCAT('text:', LOWER(SHA2(s.text_content,256))) END,
  'LEGACY_VOTE', COALESCE(p.voted_at, p.created_at)
FROM blind_pairs p JOIN submissions s ON (s.id=p.left_id OR s.id=p.right_id)
LEFT JOIN assets a ON a.id=s.asset_id
WHERE p.choice IS NOT NULL AND (a.sha256 IS NOT NULL OR s.text_content IS NOT NULL);
