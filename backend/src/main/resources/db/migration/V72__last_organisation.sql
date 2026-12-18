CREATE TABLE user_workspace_preferences (
    user_id uuid PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
    last_tenant_id uuid NOT NULL REFERENCES tenants(id) ON DELETE CASCADE
);

INSERT INTO user_workspace_preferences(user_id,last_tenant_id)
SELECT DISTINCT ON (a.actor_user_id) a.actor_user_id,a.tenant_id
FROM audit_events a
JOIN app_users u ON u.id=a.actor_user_id
JOIN tenants t ON t.id=a.tenant_id AND t.status='ACTIVE'
WHERE a.event_key='tenant.context.selected'
  AND (u.is_platform_admin OR EXISTS (
      SELECT 1 FROM tenant_memberships m
      WHERE m.user_id=u.id AND m.tenant_id=t.id AND m.status='ACTIVE'
  ))
ORDER BY a.actor_user_id,a.occurred_at DESC,a.id DESC;
