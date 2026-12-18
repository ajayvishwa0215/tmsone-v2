CREATE TABLE assistant_draft_proposals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    request_id uuid NOT NULL,
    kind varchar(24) NOT NULL CHECK (kind IN ('ORDER_DRAFT','LOAD_CONSOLIDATION','ROUTE_PREVIEW','DELAY_MESSAGE')),
    input jsonb NOT NULL,
    review jsonb NOT NULL,
    fingerprint varchar(64) NOT NULL,
    result jsonb,
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now()+interval '24 hours',
    decided_by uuid REFERENCES app_users(id),
    decided_at timestamptz,
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,request_id),
    CHECK (decided_by IS DISTINCT FROM created_by),
    CHECK ((status='PENDING' AND decided_by IS NULL AND decided_at IS NULL AND result IS NULL)
        OR (status='APPROVED' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND result IS NOT NULL)
        OR (status='REJECTED' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND result IS NULL))
);
CREATE INDEX assistant_draft_register_idx ON assistant_draft_proposals(tenant_id,branch_id,created_at DESC);
SELECT tmsone_apply_branch_policies();
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE DELETE, TRUNCATE ON assistant_draft_proposals FROM tmsone_app;
    END IF;
END;
$$;
