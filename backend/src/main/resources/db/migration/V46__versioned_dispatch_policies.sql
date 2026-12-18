CREATE TABLE transport_dispatch_policies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    effective_on date NOT NULL,
    change_reason varchar(500) NOT NULL,
    rules jsonb NOT NULL CHECK (jsonb_typeof(rules) = 'object'),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    published_by uuid REFERENCES app_users(id),
    published_at timestamptz,
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, version),
    CHECK ((published_at IS NULL) = (published_by IS NULL)),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches(tenant_id, id)
);

CREATE INDEX transport_dispatch_policy_effective_idx
    ON transport_dispatch_policies (tenant_id, branch_id, effective_on DESC, version DESC) WHERE published_at IS NOT NULL;

CREATE TABLE transport_dispatch_evidence (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    evidence jsonb NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    accepted_by uuid NOT NULL REFERENCES app_users(id),
    accepted_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, branch_id, trip_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips(tenant_id, branch_id, id)
);

CREATE INDEX transport_dispatch_evidence_trip_idx
    ON transport_dispatch_evidence (tenant_id, branch_id, trip_id, accepted_at DESC, id DESC);

CREATE TABLE transport_dispatch_exceptions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    policy_id uuid NOT NULL,
    evidence_id uuid,
    trip_changed_at timestamptz NOT NULL,
    covered_findings varchar(240) NOT NULL,
    reason varchar(500) NOT NULL,
    approved_by uuid NOT NULL REFERENCES app_users(id),
    approved_at timestamptz NOT NULL DEFAULT now(),
    used_at timestamptz,
    UNIQUE (tenant_id, branch_id, trip_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, policy_id) REFERENCES transport_dispatch_policies(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id, evidence_id) REFERENCES transport_dispatch_evidence(tenant_id, branch_id, trip_id, id)
);

CREATE INDEX transport_dispatch_exceptions_trip_idx
    ON transport_dispatch_exceptions (tenant_id, branch_id, trip_id, approved_at DESC) WHERE used_at IS NULL;

CREATE TABLE transport_dispatch_decisions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    policy_id uuid NOT NULL,
    evidence_id uuid,
    exception_id uuid,
    evaluated_by uuid NOT NULL REFERENCES app_users(id),
    decided_at timestamptz NOT NULL DEFAULT now(),
    outcome varchar(12) NOT NULL CHECK (outcome IN ('ALLOW', 'BLOCK', 'EXCEPTION')),
    findings jsonb NOT NULL CHECK (jsonb_typeof(findings) = 'array'),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, policy_id) REFERENCES transport_dispatch_policies(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id, evidence_id) REFERENCES transport_dispatch_evidence(tenant_id, branch_id, trip_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id, exception_id) REFERENCES transport_dispatch_exceptions(tenant_id, branch_id, trip_id, id)
);

CREATE INDEX transport_dispatch_decisions_trip_idx
    ON transport_dispatch_decisions (tenant_id, branch_id, trip_id, decided_at DESC, id DESC);

SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON transport_dispatch_evidence, transport_dispatch_decisions FROM tmsone_app;
        REVOKE DELETE, TRUNCATE ON transport_dispatch_policies, transport_dispatch_exceptions FROM tmsone_app;
    END IF;
END;
$$;
