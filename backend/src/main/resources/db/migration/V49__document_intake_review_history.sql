ALTER TABLE document_intake
    ADD CONSTRAINT document_intake_scope_id_key UNIQUE (tenant_id, branch_id, id);

CREATE TABLE document_intake_reviews (
    intake_id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    version integer NOT NULL CHECK (version > 1),
    action varchar(12) NOT NULL CHECK (action IN ('CORRECTION','APPROVED','REJECTED')),
    fields jsonb NOT NULL CHECK (jsonb_typeof(fields) = 'object'),
    related_id uuid,
    reason varchar(500),
    actor_id uuid NOT NULL REFERENCES app_users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, branch_id, intake_id, version),
    FOREIGN KEY (tenant_id, branch_id, intake_id) REFERENCES document_intake (tenant_id, branch_id, id),
    CHECK ((action = 'REJECTED') = (reason IS NOT NULL))
);

SELECT tmsone_apply_branch_policies();
