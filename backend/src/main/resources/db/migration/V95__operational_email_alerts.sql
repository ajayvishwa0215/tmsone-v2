CREATE TABLE operational_email_settings (
    tenant_id uuid PRIMARY KEY REFERENCES tenants(id) ON DELETE CASCADE,
    event_types text[] NOT NULL DEFAULT '{}' CHECK (event_types <@
        ARRAY['DELAYED_TRIP', 'MISSING_POD', 'COMPLIANCE_DUE']::text[]),
    revision integer NOT NULL DEFAULT 0 CHECK (revision >= 0)
);

CREATE TABLE operational_email_preferences (
    tenant_id uuid NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT false,
    locale varchar(5) NOT NULL DEFAULT 'en' CHECK (locale IN ('en','ar')),
    PRIMARY KEY (tenant_id, user_id)
);

CREATE TABLE operational_email_deliveries (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    recipient_user_id uuid NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    event_type varchar(32) NOT NULL CHECK (event_type IN ('DELAYED_TRIP', 'MISSING_POD', 'COMPLIANCE_DUE')),
    entity_id uuid NOT NULL,
    event_version varchar(32) NOT NULL,
    claim_token uuid NOT NULL,
    attempts integer NOT NULL,
    next_attempt_at timestamptz NOT NULL,
    sent_at timestamptz,
    PRIMARY KEY (tenant_id, branch_id, recipient_user_id, event_type, entity_id, event_version),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches(tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX operational_email_deliveries_claim_idx
    ON operational_email_deliveries (tenant_id, branch_id, recipient_user_id, claim_token);

ALTER TABLE operational_email_settings ENABLE ROW LEVEL SECURITY;
CREATE POLICY tmsone_tenant_scope ON operational_email_settings
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid);

ALTER TABLE operational_email_preferences ENABLE ROW LEVEL SECURITY;
CREATE POLICY tmsone_tenant_scope ON operational_email_preferences
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid);

ALTER TABLE operational_email_deliveries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tmsone_branch_scope ON operational_email_deliveries
    USING (
        tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
    )
    WITH CHECK (
        tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
    );
