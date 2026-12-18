CREATE TABLE active_account_sessions (
    account_id uuid PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
    lease_id uuid NOT NULL,
    tenant_id uuid REFERENCES tenants(id) ON DELETE CASCADE,
    auth_revision bigint NOT NULL,
    expires_at timestamptz NOT NULL
);

CREATE INDEX active_account_sessions_tenant_expiry_idx ON active_account_sessions(tenant_id, expires_at);
