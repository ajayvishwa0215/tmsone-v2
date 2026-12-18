ALTER TABLE app_users
    ADD COLUMN auth_revision bigint NOT NULL DEFAULT 0;

CREATE TABLE password_recovery_codes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    user_id uuid NOT NULL REFERENCES app_users(id),
    token_digest char(64) NOT NULL UNIQUE,
    issued_by uuid NOT NULL REFERENCES app_users(id),
    issued_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    FOREIGN KEY (tenant_id, membership_id) REFERENCES tenant_memberships(tenant_id, id)
);

CREATE INDEX password_recovery_user_active_idx ON password_recovery_codes (user_id, expires_at)
    WHERE consumed_at IS NULL;
