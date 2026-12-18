CREATE TABLE digital_driver_acknowledgements (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    acknowledged_by uuid NOT NULL REFERENCES app_users(id),
    acknowledged_at timestamptz NOT NULL DEFAULT now(),
    note varchar(1000),
    UNIQUE (tenant_id,branch_id,trip_id,driver_id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id)
);

CREATE TABLE digital_driver_inspections (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    tyres_ok boolean NOT NULL,
    brakes_ok boolean NOT NULL,
    lights_ok boolean NOT NULL,
    paperwork_ok boolean NOT NULL,
    load_secure boolean NOT NULL,
    passed boolean GENERATED ALWAYS AS (tyres_ok AND brakes_ok AND lights_ok AND paperwork_ok AND load_secure) STORED,
    note varchar(2000),
    recorded_by uuid NOT NULL REFERENCES app_users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    CHECK (passed OR nullif(btrim(note),'') IS NOT NULL),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id)
);
CREATE INDEX digital_driver_inspection_trip_idx
    ON digital_driver_inspections(tenant_id,branch_id,trip_id,driver_id,recorded_at DESC);

CREATE TABLE digital_driver_pickup_quantities (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    stop_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    loaded_quantity numeric(14,3) NOT NULL CHECK (loaded_quantity >= 0),
    recorded_by uuid NOT NULL REFERENCES app_users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,trip_id,stop_id),
    FOREIGN KEY (tenant_id,branch_id,trip_id,stop_id) REFERENCES transport_stops(tenant_id,branch_id,trip_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id)
);

CREATE TABLE digital_driver_incidents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    incident_type varchar(24) NOT NULL CHECK (incident_type IN ('BREAKDOWN','SAFETY','CARGO_DAMAGE','SITE_ISSUE','OTHER')),
    severity varchar(16) NOT NULL CHECK (severity IN ('LOW','MEDIUM','HIGH','CRITICAL')),
    location varchar(240) NOT NULL,
    details varchar(3000) NOT NULL,
    occurred_at timestamp NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','RESOLVED')),
    resolution_note varchar(2000),
    resolved_by uuid REFERENCES app_users(id),
    resolved_at timestamptz,
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id)
);
CREATE INDEX digital_driver_incident_trip_idx ON digital_driver_incidents(tenant_id,branch_id,trip_id,occurred_at DESC);

CREATE TABLE digital_driver_messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    sender_kind varchar(12) NOT NULL CHECK (sender_kind IN ('DRIVER','DISPATCH')),
    message varchar(3000) NOT NULL,
    sent_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id)
);
CREATE INDEX digital_driver_message_trip_idx ON digital_driver_messages(tenant_id,branch_id,trip_id,sent_at DESC);

CREATE TABLE digital_driver_expenses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    vehicle_id uuid,
    category varchar(16) NOT NULL CHECK (category IN ('FUEL','TOLLS')),
    incurred_on date NOT NULL,
    amount numeric(16,2) NOT NULL CHECK (amount > 0),
    reference varchar(120) NOT NULL,
    notes varchar(2000),
    file_name varchar(160),
    content_type varchar(32),
    file_bytes bytea CHECK (octet_length(file_bytes) <= 8388608),
    status varchar(12) NOT NULL DEFAULT 'SUBMITTED' CHECK (status IN ('SUBMITTED','VERIFIED','RETURNED')),
    review_note varchar(2000),
    reviewed_by uuid REFERENCES app_users(id),
    reviewed_at timestamptz,
    cost_id uuid,
    fuel_fill_id uuid REFERENCES fleet_fuel_fills(id),
    submitted_by uuid NOT NULL REFERENCES app_users(id),
    submitted_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,cost_id) REFERENCES commercial_cost_actuals(tenant_id,branch_id,id),
    CHECK (num_nonnulls(file_name,content_type,file_bytes) IN (0,3)),
    CHECK (fuel_fill_id IS NULL OR category='FUEL'),
    CHECK (cost_id IS NULL OR category='TOLLS')
);
CREATE UNIQUE INDEX digital_driver_expense_reference_idx
    ON digital_driver_expenses(tenant_id,branch_id,category,lower(reference)) WHERE status<>'RETURNED';
CREATE UNIQUE INDEX digital_driver_expense_cost_idx ON digital_driver_expenses(cost_id) WHERE cost_id IS NOT NULL;
CREATE UNIQUE INDEX digital_driver_expense_fill_idx ON digital_driver_expenses(fuel_fill_id) WHERE fuel_fill_id IS NOT NULL;
CREATE INDEX digital_driver_expense_trip_idx ON digital_driver_expenses(tenant_id,branch_id,trip_id,submitted_at DESC);

CREATE TABLE digital_driver_closures (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('REQUESTED','RETURNED','CLOSED')),
    request_note varchar(2000),
    requested_by uuid NOT NULL REFERENCES app_users(id),
    requested_at timestamptz NOT NULL DEFAULT now(),
    review_note varchar(2000),
    reviewed_by uuid REFERENCES app_users(id),
    reviewed_at timestamptz,
    UNIQUE (tenant_id,branch_id,trip_id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id)
);
