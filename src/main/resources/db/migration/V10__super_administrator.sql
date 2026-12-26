ALTER TABLE user_accounts DROP CHECK ck_user_role,
  ADD CONSTRAINT ck_user_role CHECK (role IN ('USER','ADMIN','SUPER_ADMIN'));

-- Upgrade only the earliest active administrator actually created by deployment.
-- An arbitrary ADMIN or an existing ordinary account never gains ownership.
SET @obh_original_admin = (
  SELECT u.id FROM user_accounts u JOIN audit_events a
    ON a.subject_id=u.id AND a.actor_id=u.id AND a.action='ADMIN_BOOTSTRAPPED'
  WHERE u.role='ADMIN' AND u.disabled=FALSE
    AND NOT EXISTS (SELECT 1 FROM user_accounts s WHERE s.role='SUPER_ADMIN')
  ORDER BY a.created_at,a.id LIMIT 1
);
INSERT INTO audit_events(id,created_at,actor_id,action,subject_id,note)
  SELECT UUID(),UTC_TIMESTAMP(6),id,'SUPER_ADMIN_MIGRATED',id,
    'Original deployment administrator upgraded by V10; other accounts unchanged'
  FROM user_accounts WHERE id=@obh_original_admin;
UPDATE user_accounts SET role='SUPER_ADMIN' WHERE id=@obh_original_admin;
