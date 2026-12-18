CREATE SEQUENCE commercial_invoice_number START 6001;
CREATE SEQUENCE commercial_credit_number START 1001;
CREATE SEQUENCE commercial_settlement_number START 7001;

CREATE TABLE commercial_invoices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    reference varchar(32) NOT NULL,
    customer_id uuid NOT NULL,
    customer_name varchar(180) NOT NULL,
    seller_name varchar(180) NOT NULL,
    customer_tax_id varchar(40),
    seller_tax_id varchar(40),
    document_type varchar(8) NOT NULL DEFAULT 'INVOICE' CHECK (document_type IN ('INVOICE','CREDIT')),
    credit_of uuid,
    status varchar(10) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','APPROVED','ISSUED','VOID')),
    currency char(3) NOT NULL,
    tax_rate numeric(7,4) NOT NULL CHECK (tax_rate BETWEEN 0 AND 100),
    service_on date NOT NULL,
    invoice_on date NOT NULL,
    due_on date NOT NULL CHECK (due_on >= invoice_on),
    purchase_reference varchar(120),
    notes varchar(2000),
    net_amount numeric(18,2) NOT NULL DEFAULT 0,
    tax_amount numeric(18,2) NOT NULL DEFAULT 0,
    total_amount numeric(18,2) NOT NULL DEFAULT 0 CHECK (total_amount = net_amount + tax_amount),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    approved_at timestamptz,
    issued_at timestamptz,
    export_reference varchar(120),
    exported_at timestamptz,
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches(tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, customer_id) REFERENCES transport_customers(tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, reference),
    UNIQUE (credit_of),
    FOREIGN KEY (tenant_id, branch_id, credit_of) REFERENCES commercial_invoices(tenant_id, branch_id, id),
    CHECK ((document_type='INVOICE' AND credit_of IS NULL) OR (document_type='CREDIT' AND credit_of IS NOT NULL))
);
CREATE INDEX commercial_invoice_branch_status_idx ON commercial_invoices (tenant_id, branch_id, status, invoice_on DESC);

CREATE TABLE commercial_invoice_orders (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    order_id uuid NOT NULL,
    active boolean NOT NULL DEFAULT true,
    PRIMARY KEY (tenant_id, branch_id, invoice_id, order_id),
    FOREIGN KEY (tenant_id, branch_id, invoice_id) REFERENCES commercial_invoices(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, order_id) REFERENCES transport_orders(tenant_id, branch_id, id)
);
CREATE UNIQUE INDEX commercial_invoice_one_active_order_idx ON commercial_invoice_orders (tenant_id, branch_id, order_id)
    WHERE active;

CREATE TABLE commercial_invoice_lines (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    order_id uuid NOT NULL,
    contract_id uuid,
    rate_version_id uuid,
    line_no integer NOT NULL CHECK (line_no > 0),
    service_on date NOT NULL,
    charge_code varchar(20) NOT NULL CHECK (charge_code IN ('BASE','FUEL_SURCHARGE','WAITING','DETENTION','TOLL','LOADING','UNLOADING','OTHER')),
    description varchar(240) NOT NULL,
    pricing_basis varchar(24) NOT NULL,
    pricing_source varchar(32) NOT NULL,
    pricing_warning varchar(32),
    quantity numeric(18,4) NOT NULL CHECK (quantity > 0),
    unit_price numeric(18,4) NOT NULL CHECK (unit_price >= 0),
    expected_amount numeric(18,2) NOT NULL,
    net_amount numeric(18,2) NOT NULL,
    tax_amount numeric(18,2) NOT NULL,
    adjustment_reason varchar(500),
    FOREIGN KEY (tenant_id, branch_id, invoice_id) REFERENCES commercial_invoices(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id, order_id) REFERENCES transport_trip_orders(tenant_id, branch_id, trip_id, order_id),
    FOREIGN KEY (tenant_id, branch_id, contract_id) REFERENCES commercial_contracts(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, rate_version_id) REFERENCES commercial_rate_versions(tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, invoice_id, line_no)
);
CREATE INDEX commercial_invoice_lines_trip_idx ON commercial_invoice_lines (tenant_id, branch_id, trip_id, order_id);

CREATE TABLE commercial_settlements (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    reference varchar(32) NOT NULL DEFAULT ('SET-' || nextval('commercial_settlement_number')),
    trip_id uuid NOT NULL,
    vehicle_id uuid,
    driver_id uuid,
    payee_type varchar(10) NOT NULL CHECK (payee_type IN ('DRIVER','CARRIER')),
    payee_name varchar(180) NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','APPROVED','SETTLED','VOID')),
    currency char(3) NOT NULL,
    service_on date NOT NULL,
    pay_basis varchar(16) NOT NULL CHECK (pay_basis IN ('PER_TRIP','PER_DAY','PER_KM','HOURLY','FIXED','SALARY')),
    units numeric(14,3) NOT NULL CHECK (units > 0),
    unit_rate numeric(16,2) NOT NULL CHECK (unit_rate >= 0),
    base_amount numeric(18,2) NOT NULL CHECK (base_amount >= 0),
    allowances numeric(16,2) NOT NULL DEFAULT 0 CHECK (allowances >= 0),
    deductions numeric(16,2) NOT NULL DEFAULT 0 CHECK (deductions >= 0),
    net_amount numeric(18,2) NOT NULL CHECK (net_amount >= 0 AND net_amount = base_amount + allowances - deductions),
    source_reference varchar(120),
    notes varchar(2000),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    approved_at timestamptz,
    settled_at timestamptz,
    payment_reference varchar(120),
    export_reference varchar(120),
    exported_at timestamptz,
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches(tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, driver_id) REFERENCES transport_resources(tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, reference),
    CHECK ((payee_type='DRIVER' AND driver_id IS NOT NULL) OR (payee_type='CARRIER' AND driver_id IS NULL))
);
CREATE UNIQUE INDEX commercial_active_driver_settlement ON commercial_settlements (tenant_id, branch_id, trip_id, driver_id)
    WHERE status <> 'VOID' AND payee_type='DRIVER';
CREATE UNIQUE INDEX commercial_active_carrier_settlement ON commercial_settlements (tenant_id, branch_id, trip_id, lower(payee_name))
    WHERE status <> 'VOID' AND payee_type='CARRIER';
CREATE INDEX commercial_settlement_branch_status_idx ON commercial_settlements (tenant_id, branch_id, status, service_on DESC);

CREATE TABLE commercial_invoice_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    action varchar(24) NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    notes varchar(1000),
    occurred_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, invoice_id) REFERENCES commercial_invoices(tenant_id, branch_id, id)
);
CREATE INDEX commercial_invoice_events_history_idx ON commercial_invoice_events (tenant_id, branch_id, invoice_id, occurred_at DESC);

CREATE TABLE commercial_settlement_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    settlement_id uuid NOT NULL,
    action varchar(24) NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    notes varchar(1000),
    occurred_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, settlement_id) REFERENCES commercial_settlements(tenant_id, branch_id, id)
);
CREATE INDEX commercial_settlement_events_history_idx ON commercial_settlement_events (tenant_id, branch_id, settlement_id, occurred_at DESC);
