CREATE TABLE transport_load_reallocations (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    source_load_id uuid NOT NULL,
    target_load_id uuid,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    requested_operation char(64) NOT NULL,
    preview_token char(64) NOT NULL,
    evidence jsonb NOT NULL,
    applied_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,source_load_id) REFERENCES transport_loads (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,target_load_id) REFERENCES transport_loads (tenant_id,branch_id,id),
    CHECK (source_load_id<>target_load_id)
);

CREATE INDEX transport_load_reallocation_source_idx
    ON transport_load_reallocations (tenant_id,branch_id,source_load_id,applied_at DESC);
CREATE INDEX transport_load_reallocation_target_idx
    ON transport_load_reallocations (tenant_id,branch_id,target_load_id,applied_at DESC) WHERE target_load_id IS NOT NULL;

SELECT tmsone_apply_branch_policies();
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        GRANT SELECT, INSERT ON transport_load_reallocations TO tmsone_app;
        REVOKE UPDATE, DELETE, TRUNCATE ON transport_load_reallocations FROM tmsone_app;
    END IF;
END $$;
