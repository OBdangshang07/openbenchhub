-- Audit/worker writes advance this row in the same transaction as their evidence.
-- Readers use the revision and ranking data from one REPEATABLE READ snapshot.
CREATE TABLE ranking_read_revision (
    id tinyint PRIMARY KEY,
    revision bigint NOT NULL
) ENGINE=InnoDB;
INSERT INTO ranking_read_revision VALUES (1, 0);
