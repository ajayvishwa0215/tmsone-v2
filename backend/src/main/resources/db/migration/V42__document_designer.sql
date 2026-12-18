CREATE TABLE digital_print_templates (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    document_type varchar(24) NOT NULL CHECK (document_type IN (
        'TRIP_SHEET', 'INVOICE', 'CREDIT_NOTE', 'SETTLEMENT', 'JOB_CARD',
        'GOODS_RECEIPT', 'PURCHASE_REQUEST', 'PURCHASE_ORDER'
    )),
    customer_id uuid,
    name varchar(120) NOT NULL CHECK (length(btrim(name)) > 0),
    version integer NOT NULL DEFAULT 1 CHECK (version > 0),
    draft_layout jsonb NOT NULL CHECK (jsonb_typeof(draft_layout) = 'object'),
    published_version integer,
    published_layout jsonb,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, customer_id) REFERENCES transport_customers (tenant_id, branch_id, id),
    CHECK (customer_id IS NULL OR document_type IN ('TRIP_SHEET', 'INVOICE', 'CREDIT_NOTE')),
    CHECK (
        (published_version IS NULL AND published_layout IS NULL)
        OR (published_version IS NOT NULL AND published_layout IS NOT NULL
            AND published_version > 0 AND published_version <= version AND jsonb_typeof(published_layout) = 'object')
    )
);

CREATE INDEX digital_print_templates_branch_idx ON digital_print_templates (tenant_id, branch_id, updated_at DESC);
CREATE UNIQUE INDEX digital_print_templates_one_published_idx
    ON digital_print_templates (tenant_id, branch_id, document_type, customer_id) NULLS NOT DISTINCT
    WHERE published_layout IS NOT NULL;

SELECT tmsone_apply_branch_policies();
