CREATE TABLE transport_ltl_commits (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    request_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    fingerprint varchar(64) NOT NULL,
    load_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,request_id),
    FOREIGN KEY (tenant_id,branch_id,load_id) REFERENCES transport_loads(tenant_id,branch_id,id)
);
SELECT tmsone_apply_branch_policies();
