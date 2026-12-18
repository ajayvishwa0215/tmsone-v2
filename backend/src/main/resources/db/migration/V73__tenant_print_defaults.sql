CREATE TABLE tenant_print_defaults (
    tenant_id uuid NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    document_type varchar(24) NOT NULL CHECK (document_type IN (
        'TRIP_SHEET', 'INVOICE', 'CREDIT_NOTE', 'SETTLEMENT', 'JOB_CARD',
        'GOODS_RECEIPT', 'PURCHASE_REQUEST', 'PURCHASE_ORDER', 'CARRIER_AWARD'
    )),
    template_id uuid NOT NULL,
    selection_id uuid NOT NULL DEFAULT gen_random_uuid() UNIQUE,
    snapshot_name varchar(120),
    snapshot_layout jsonb,
    PRIMARY KEY (tenant_id, document_type),
    CHECK (
        (snapshot_name IS NULL AND snapshot_layout IS NULL)
        OR (snapshot_name IS NOT NULL AND snapshot_layout IS NOT NULL AND jsonb_typeof(snapshot_layout) = 'object')
    )
);

ALTER TABLE tenant_print_defaults ENABLE ROW LEVEL SECURITY;
CREATE POLICY tmsone_tenant_scope ON tenant_print_defaults
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid);
