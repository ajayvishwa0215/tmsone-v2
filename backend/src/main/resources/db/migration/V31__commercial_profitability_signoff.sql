CREATE TABLE commercial_profitability_periods (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    start_on date NOT NULL,
    end_on date NOT NULL CHECK (end_on >= start_on AND end_on-start_on <= 365),
    currency char(3) NOT NULL,
    allocation_policy jsonb NOT NULL CHECK (jsonb_typeof(allocation_policy)='array'),
    signed_by uuid NOT NULL REFERENCES app_users(id),
    signed_by_name varchar(180) NOT NULL,
    signed_at timestamptz NOT NULL DEFAULT now(),
    note varchar(1000),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,id)
);
CREATE INDEX commercial_profitability_periods_scope_idx
    ON commercial_profitability_periods(tenant_id,branch_id,start_on,end_on);

CREATE TABLE commercial_profitability_days (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    signed_on date NOT NULL,
    period_id uuid NOT NULL,
    PRIMARY KEY (tenant_id,branch_id,signed_on),
    FOREIGN KEY (tenant_id,branch_id,period_id) REFERENCES commercial_profitability_periods(tenant_id,branch_id,id)
);
CREATE TABLE commercial_profitability_entries (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    period_id uuid NOT NULL,
    dimension varchar(16) NOT NULL CHECK (dimension IN ('TRIP','TRUCK','CUSTOMER','ROUTE','CONTRACT')),
    group_key text NOT NULL,
    group_label text NOT NULL,
    job_id uuid,
    trip_id uuid,
    job_reference varchar(240),
    order_id uuid,
    order_reference varchar(32),
    invoice_id uuid,
    customer_name varchar(180),
    lane text,
    contract_code varchar(40),
    service_on date NOT NULL,
    expected numeric NOT NULL,
    revenue numeric NOT NULL,
    estimated numeric NOT NULL,
    actual numeric NOT NULL,
    FOREIGN KEY (tenant_id,branch_id,period_id) REFERENCES commercial_profitability_periods(tenant_id,branch_id,id)
);
CREATE INDEX commercial_profitability_entries_scope_idx
    ON commercial_profitability_entries(tenant_id,branch_id,dimension,service_on);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        GRANT SELECT, INSERT ON commercial_profitability_periods, commercial_profitability_days, commercial_profitability_entries TO tmsone_app;
        REVOKE UPDATE, DELETE, TRUNCATE ON commercial_profitability_periods, commercial_profitability_days, commercial_profitability_entries FROM tmsone_app;
    END IF;
END $$;
