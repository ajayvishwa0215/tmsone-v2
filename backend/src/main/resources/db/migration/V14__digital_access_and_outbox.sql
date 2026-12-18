CREATE TABLE digital_partner_accounts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    kind varchar(8) NOT NULL CHECK (kind IN ('CUSTOMER','CARRIER','DRIVER')),
    subject_id uuid NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','SUSPENDED')),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    FOREIGN KEY (tenant_id,membership_id) REFERENCES tenant_memberships(tenant_id,id),
    UNIQUE (tenant_id,membership_id)
);
CREATE INDEX digital_partner_branch_idx ON digital_partner_accounts(tenant_id,branch_id,kind,subject_id);

CREATE TABLE digital_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    event_key varchar(100) NOT NULL,
    entity_type varchar(100) NOT NULL,
    entity_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    schema_version integer NOT NULL DEFAULT 1 CHECK (schema_version > 0),
    status varchar(14) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','PUBLISHED','FAILED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)
);
CREATE INDEX digital_outbox_pending_idx ON digital_outbox(created_at,id) WHERE status='PENDING';
CREATE INDEX digital_outbox_entity_idx ON digital_outbox(tenant_id,branch_id,entity_type,entity_id);
