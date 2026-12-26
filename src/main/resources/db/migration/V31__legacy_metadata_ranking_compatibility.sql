-- Preserve legacy declared-name ranking when only the reasoning setting is corrected.
CREATE OR REPLACE ALGORITHM=MERGE VIEW effective_submissions AS
 SELECT s.id,s.created_at,s.version_id,s.owner_id,s.status,s.idempotency_key,s.request_hash,
 s.content_hash,
 CASE WHEN m.submission_id IS NULL THEN
 CASE WHEN a.basis='ADMIN_CORRECTION' THEN JSON_SET(s.run_config_json,'$.model',i.display_name) ELSE s.run_config_json END
 ELSE JSON_SET(s.run_config_json,
   '$.model',CASE WHEN a.basis='ADMIN_CORRECTION' THEN i.display_name ELSE m.model_name END,
   '$.reasoningEffort',m.reasoning_effort) END AS run_config_json,
 s.provenance,s.leaderboard_eligibility,s.text_content,s.asset_id,s.sealed_at,s.moderation_note,
 s.revision,s.preview_entrypoint,s.owner_hidden,
 COALESCE(m.associate_model,s.model_association_enabled) AS model_association_enabled,
 (COALESCE(a.basis='ADMIN_CORRECTION',FALSE) OR m.submission_id IS NULL OR
   (m.model_status='CONFIRMED' AND m.associate_model AND m.model_name IS NOT NULL) OR
   (m.model_source='LEGACY' AND m.model_name IS NOT NULL)) AS model_rank_eligible,
 (COALESCE(m.reasoning_status='PENDING',FALSE) OR
  (NOT COALESCE(a.basis='ADMIN_CORRECTION',FALSE) AND COALESCE(m.model_status='PENDING',FALSE))) AS metadata_pending
 FROM submissions s
 LEFT JOIN submission_model_metadata m ON m.submission_id=s.id
 LEFT JOIN submission_model_assignments a ON a.submission_id=s.id
 LEFT JOIN model_identities i ON i.id=a.model_identity_id;
