CREATE TABLE document_intake (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    kind varchar(24) NOT NULL CHECK (kind IN ('ORDER', 'DELIVERY_NOTE', 'CARRIER_INVOICE')),
    status varchar(12) NOT NULL DEFAULT 'REVIEW' CHECK (status IN ('REVIEW', 'APPROVED', 'REJECTED')),
    version integer NOT NULL DEFAULT 1 CHECK (version > 0),
    filename varchar(160) NOT NULL,
    media_type varchar(32) NOT NULL CHECK (media_type IN ('application/pdf','image/png','image/jpeg')),
    checksum bytea NOT NULL CHECK (octet_length(checksum) = 32),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 8388608),
    page_count integer NOT NULL CHECK (page_count BETWEEN 1 AND 8),
    extraction jsonb NOT NULL CHECK (jsonb_typeof(extraction) = 'object'),
    reviewed_fields jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(reviewed_fields) = 'object'),
    related_id uuid,
    result_id uuid,
    result_reference varchar(180),
    rejection_reason varchar(500),
    created_by uuid NOT NULL REFERENCES app_users(id),
    reviewed_by uuid REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    UNIQUE (tenant_id, branch_id, checksum),
    CHECK ((status = 'APPROVED') = (result_id IS NOT NULL)),
    CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL))
);

CREATE INDEX document_intake_branch_idx ON document_intake(tenant_id, branch_id, kind, updated_at DESC);

SELECT tmsone_apply_branch_policies();
