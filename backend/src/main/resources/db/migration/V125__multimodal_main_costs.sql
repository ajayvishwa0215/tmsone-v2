CREATE TABLE transport_multimodal_main_costs (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    order_id uuid NOT NULL,
    kind varchar(8) NOT NULL CHECK (kind IN ('ESTIMATE','ACTUAL')),
    amount numeric(16,2) NOT NULL CHECK (amount>=0),
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    reference varchar(240) NOT NULL CHECK (btrim(reference)<>''),
    notes varchar(2000),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,order_id,kind),
    FOREIGN KEY (tenant_id,branch_id,order_id)
        REFERENCES transport_multimodal_shipments (tenant_id,branch_id,order_id)
);

ALTER TABLE transport_multimodal_main_costs ENABLE ROW LEVEL SECURITY;

CREATE POLICY multimodal_main_cost_read ON transport_multimodal_main_costs FOR SELECT
    USING (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid
        AND branch_id=nullif(current_setting('tmsone.branch_id',true),'')::uuid);

CREATE POLICY multimodal_main_cost_create ON transport_multimodal_main_costs FOR INSERT
    WITH CHECK (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid
        AND branch_id=nullif(current_setting('tmsone.branch_id',true),'')::uuid
        AND updated_by=nullif(current_setting('tmsone.actor_id',true),'')::uuid);

CREATE POLICY multimodal_main_cost_update ON transport_multimodal_main_costs FOR UPDATE
    USING (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid
        AND branch_id=nullif(current_setting('tmsone.branch_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid
        AND branch_id=nullif(current_setting('tmsone.branch_id',true),'')::uuid
        AND updated_by=nullif(current_setting('tmsone.actor_id',true),'')::uuid);
