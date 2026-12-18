CREATE TABLE master_data_records (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    kind varchar(24) NOT NULL CHECK (kind IN ('LOCATION','ZONE','LANE','CONSIGNEE','COMMODITY','HANDLING_UNIT',
      'GPS_DEVICE','CONTAINER','CHARGE_CODE','EXPENSE_CODE','MILESTONE_TEMPLATE','REASON_CODE','DOCUMENT_TYPE')),
    code varchar(40) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,39}$'),
    name varchar(180) NOT NULL CHECK (btrim(name) <> ''),
    name_ar varchar(180),
    active boolean NOT NULL DEFAULT true,
    version integer NOT NULL DEFAULT 1 CHECK (version > 0),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid REFERENCES app_users(id),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,kind,code)
);

ALTER TABLE transport_customers
    ADD COLUMN billing_address varchar(500),
    ADD COLUMN trn varchar(15) CHECK (trn ~ '^[0-9]{15}$'),
    ADD COLUMN credit_terms_days integer CHECK (credit_terms_days BETWEEN 0 AND 365),
    ADD COLUMN sla_notes varchar(2000),
    ADD COLUMN notification_preference varchar(12) CHECK (notification_preference IN ('EMAIL','SMS','PORTAL','NONE')),
    ADD COLUMN active boolean NOT NULL DEFAULT true;

ALTER TABLE transport_orders
    ADD COLUMN master_data jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(master_data) = 'object'),
    ADD COLUMN master_snapshot jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(master_snapshot) = 'object');

ALTER TABLE transport_stops
    ADD COLUMN location_id uuid,
    ADD COLUMN location_snapshot jsonb CHECK (jsonb_typeof(location_snapshot) = 'object'),
    ADD FOREIGN KEY (tenant_id,branch_id,location_id) REFERENCES master_data_records(tenant_id,branch_id,id);

ALTER TABLE transport_events
    ADD COLUMN reason_code_id uuid,
    ADD COLUMN reason_snapshot jsonb CHECK (jsonb_typeof(reason_snapshot) = 'object'),
    ADD FOREIGN KEY (tenant_id,branch_id,reason_code_id) REFERENCES master_data_records(tenant_id,branch_id,id);

ALTER TABLE transport_pods
    ADD COLUMN reason_code_id uuid,
    ADD COLUMN reason_snapshot jsonb CHECK (jsonb_typeof(reason_snapshot) = 'object'),
    ADD FOREIGN KEY (tenant_id,branch_id,reason_code_id) REFERENCES master_data_records(tenant_id,branch_id,id);

ALTER TABLE transport_partial_deliveries
    ADD COLUMN reason_code_id uuid,
    ADD COLUMN reason_snapshot jsonb CHECK (jsonb_typeof(reason_snapshot) = 'object'),
    ADD FOREIGN KEY (tenant_id,branch_id,reason_code_id) REFERENCES master_data_records(tenant_id,branch_id,id);

ALTER TABLE fleet_compliance_records
    ADD COLUMN document_type_id uuid,
    ADD COLUMN document_type_snapshot jsonb CHECK (jsonb_typeof(document_type_snapshot) = 'object'),
    ADD FOREIGN KEY (tenant_id,branch_id,document_type_id) REFERENCES master_data_records(tenant_id,branch_id,id);

SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE DELETE, TRUNCATE ON master_data_records FROM tmsone_app;
    END IF;
END;
$$;
