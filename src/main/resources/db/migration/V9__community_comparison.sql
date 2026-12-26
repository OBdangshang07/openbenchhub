-- Existing pairs were issued under the strict comparison rules. New pairs explicitly
-- record eligibility; community preference votes must not silently enter model rankings.
ALTER TABLE blind_pairs ADD COLUMN ranking_eligible boolean NOT NULL DEFAULT true;
