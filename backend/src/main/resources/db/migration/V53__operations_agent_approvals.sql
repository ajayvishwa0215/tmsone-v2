CREATE TABLE operations_agent_proposals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    request_id uuid NOT NULL,
    kind varchar(24) NOT NULL CHECK (kind IN ('TRIP_DRAFT','DRIVER_MESSAGE','POD_FOLLOW_UP','INVOICE_DRAFT')),
    source_id uuid NOT NULL,
    inputs jsonb NOT NULL,
    reviewed_snapshot jsonb NOT NULL,
    receipt jsonb,
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPLIED','REJECTED')),
    requested_by uuid NOT NULL REFERENCES app_users(id),
    requested_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now()+interval '24 hours',
    decided_by uuid REFERENCES app_users(id),
    decided_at timestamptz,
    decision_note varchar(1000),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,request_id),
    CHECK (decided_by IS DISTINCT FROM requested_by),
    CHECK ((status='PENDING' AND decided_by IS NULL AND decided_at IS NULL AND receipt IS NULL)
        OR (status='APPLIED' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND receipt IS NOT NULL)
        OR (status='REJECTED' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND receipt IS NULL))
);
CREATE INDEX operations_agent_register_idx ON operations_agent_proposals(tenant_id,branch_id,requested_at DESC);
SELECT tmsone_apply_branch_policies();
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE DELETE, TRUNCATE ON operations_agent_proposals FROM tmsone_app;
    END IF;
END;
$$;
