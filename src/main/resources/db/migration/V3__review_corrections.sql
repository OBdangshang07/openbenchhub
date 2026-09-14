CREATE INDEX ix_evaluation_submission ON evaluations(submission_id);
ALTER TABLE evaluations DROP INDEX uk_evaluation_once;
ALTER TABLE evaluations ADD COLUMN review_round int NOT NULL DEFAULT 0;
ALTER TABLE evaluations ADD UNIQUE KEY uk_evaluation_round(submission_id,evaluator_id,method,rubric_hash,review_round);
