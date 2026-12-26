-- A user may switch between active anonymous/community rounds before voting.
-- Unvoted allocations can coexist; one sealed vote per account and combination
-- is enforced in MySQL as well as by the per-account transaction lock.
ALTER TABLE blind_pairs
  DROP INDEX uk_pair_user_version,
  ADD COLUMN sealed_pair_key varchar(73) GENERATED ALWAYS AS
    (CASE WHEN choice IS NOT NULL THEN pair_key ELSE NULL END) STORED,
  ADD UNIQUE KEY uk_sealed_pair(user_id,version_id,sealed_pair_key),
  ADD INDEX ix_pair_history(user_id,version_id,pair_key);
