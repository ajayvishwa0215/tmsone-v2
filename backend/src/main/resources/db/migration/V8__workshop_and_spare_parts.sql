CREATE SEQUENCE fleet_work_order_number START WITH 3001;
CREATE SEQUENCE fleet_service_number START WITH 4001;
CREATE SEQUENCE fleet_parts_purchase_number START WITH 5001;

CREATE TABLE fleet_work_orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    code varchar(32) NOT NULL DEFAULT ('JC-' || nextval('fleet_work_order_number')),
    category varchar(30) NOT NULL CHECK (category IN ('PREVENTIVE','CORRECTIVE','BREAKDOWN','INSPECTION','TYRE','ELECTRICAL','ENGINE')),
    description varchar(2000) NOT NULL,
    priority varchar(12) NOT NULL CHECK (priority IN ('ROUTINE','LOW','NORMAL','HIGH','URGENT')),
    odometer_km bigint CHECK (odometer_km >= 0),
    reported_by varchar(180),
    workshop varchar(180),
    mechanic varchar(180),
    bay varchar(20),
    target_date date,
    estimated_labour numeric(16,2) NOT NULL DEFAULT 0 CHECK (estimated_labour >= 0),
    estimated_parts numeric(16,2) NOT NULL DEFAULT 0 CHECK (estimated_parts >= 0),
    actual_labour numeric(16,2) CHECK (actual_labour >= 0),
    actual_other numeric(16,2) CHECK (actual_other >= 0),
    blocks_dispatch boolean NOT NULL DEFAULT false,
    status varchar(20) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','IN_PROGRESS','WAITING_PARTS','COMPLETED','CANCELLED')),
    notes varchar(2000),
    completion_note varchar(2000),
    opened_at timestamp NOT NULL,
    offroad_at timestamp,
    started_at timestamp,
    finished_at timestamp,
    breakdown_at timestamp,
    breakdown_location varchar(240),
    severity varchar(20) CHECK (severity IN ('MINOR','MAJOR','IMMOBILIZED','SAFETY_CRITICAL')),
    driver_id uuid,
    driver_contact varchar(180),
    recovery_required varchar(10) CHECK (recovery_required IN ('YES','NO','ASSESS')),
    replacement_needed boolean,
    replacement_vehicle_id uuid,
    trip_id uuid,
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, driver_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, replacement_vehicle_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, code)
);
CREATE INDEX fleet_work_order_readiness_idx ON fleet_work_orders (tenant_id, branch_id, vehicle_id)
    WHERE blocks_dispatch AND status IN ('OPEN','IN_PROGRESS','WAITING_PARTS');

CREATE TABLE fleet_work_order_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    job_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users (id),
    occurred_at timestamp NOT NULL,
    action varchar(28) NOT NULL,
    note varchar(2000),
    FOREIGN KEY (tenant_id, branch_id, job_id) REFERENCES fleet_work_orders (tenant_id, branch_id, id)
);
CREATE INDEX fleet_work_order_events_job_idx ON fleet_work_order_events (tenant_id, branch_id, job_id, occurred_at DESC);

CREATE TABLE fleet_service_schedules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    code varchar(32) NOT NULL DEFAULT ('PM-' || nextval('fleet_service_number')),
    package varchar(35) NOT NULL CHECK (package IN ('OIL','A_SERVICE','B_SERVICE','BRAKE_INSPECTION','TYRE_INSPECTION','FULL_PREVENTIVE')),
    due_date date,
    due_odometer_km bigint CHECK (due_odometer_km >= 0),
    workshop varchar(180),
    bay varchar(20),
    notes varchar(2000),
    status varchar(14) NOT NULL DEFAULT 'SCHEDULED' CHECK (status IN ('SCHEDULED','CONVERTED','CANCELLED')),
    work_order_id uuid,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CHECK (due_date IS NOT NULL OR due_odometer_km IS NOT NULL),
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, work_order_id) REFERENCES fleet_work_orders (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, code)
);
CREATE INDEX fleet_service_schedules_branch_idx ON fleet_service_schedules (tenant_id, branch_id, status);

CREATE TABLE fleet_stores (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, code)
);

CREATE TABLE fleet_spare_parts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    sku varchar(60) NOT NULL,
    description varchar(180) NOT NULL,
    specification varchar(500),
    unit varchar(20) NOT NULL DEFAULT 'EA',
    reorder_level numeric(16,3) NOT NULL DEFAULT 0 CHECK (reorder_level >= 0),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, sku)
);

CREATE TABLE fleet_stock_balances (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    part_id uuid NOT NULL,
    store_id uuid NOT NULL,
    bin varchar(60) NOT NULL,
    on_hand numeric(16,3) NOT NULL DEFAULT 0 CHECK (on_hand >= 0),
    reserved numeric(16,3) NOT NULL DEFAULT 0 CHECK (reserved >= 0 AND reserved <= on_hand),
    quarantined numeric(16,3) NOT NULL DEFAULT 0 CHECK (quarantined >= 0),
    unit_cost numeric(16,4) NOT NULL DEFAULT 0 CHECK (unit_cost >= 0),
    FOREIGN KEY (tenant_id, branch_id, part_id) REFERENCES fleet_spare_parts (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, store_id) REFERENCES fleet_stores (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, store_id, bin, part_id)
);

CREATE TABLE fleet_part_reservations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    balance_id uuid NOT NULL,
    job_id uuid NOT NULL,
    quantity numeric(16,3) NOT NULL CHECK (quantity > 0),
    remaining numeric(16,3) NOT NULL CHECK (remaining >= 0 AND remaining <= quantity),
    status varchar(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','FULFILLED','RELEASED')),
    FOREIGN KEY (tenant_id, branch_id, balance_id) REFERENCES fleet_stock_balances (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, job_id) REFERENCES fleet_work_orders (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id)
);
CREATE INDEX fleet_part_reservations_job_idx ON fleet_part_reservations (tenant_id, branch_id, job_id) WHERE status = 'ACTIVE';

CREATE TABLE fleet_parts_purchase_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    code varchar(32) NOT NULL DEFAULT ('PR-' || nextval('fleet_parts_purchase_number')),
    part_id uuid NOT NULL,
    store_id uuid NOT NULL,
    job_id uuid,
    quantity numeric(16,3) NOT NULL CHECK (quantity > 0),
    received numeric(16,3) NOT NULL DEFAULT 0 CHECK (received >= 0 AND received <= quantity),
    required_date date NOT NULL,
    suggested_supplier varchar(180),
    reason varchar(2000),
    status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED','PART_RECEIVED','RECEIVED','CANCELLED')),
    requested_by uuid NOT NULL REFERENCES app_users (id),
    requested_at timestamp with time zone NOT NULL DEFAULT now(),
    decided_by uuid REFERENCES app_users (id),
    decided_at timestamp with time zone,
    decision_note varchar(2000),
    FOREIGN KEY (tenant_id, branch_id, part_id) REFERENCES fleet_spare_parts (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, store_id) REFERENCES fleet_stores (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, job_id) REFERENCES fleet_work_orders (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, code)
);

CREATE TABLE fleet_stock_movements (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    balance_id uuid NOT NULL,
    job_id uuid,
    movement_type varchar(14) NOT NULL CHECK (movement_type IN ('RECEIPT','RESERVE','RELEASE','ISSUE','RETURN','QUARANTINE')),
    quantity numeric(16,3) NOT NULL CHECK (quantity > 0),
    unit_cost numeric(16,4) NOT NULL CHECK (unit_cost >= 0),
    value_amount numeric(16,2) NOT NULL DEFAULT 0 CHECK (value_amount >= 0),
    posted_date date NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users (id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    supplier varchar(180),
    purchase_order varchar(120),
    batch_serial varchar(120),
    mechanic varchar(180),
    origin_issue_id uuid,
    reservation_id uuid,
    request_id uuid,
    return_condition varchar(20) CHECK (return_condition IN ('UNUSED','SEALED','DAMAGED','WARRANTY')),
    notes varchar(2000),
    FOREIGN KEY (tenant_id, branch_id, balance_id) REFERENCES fleet_stock_balances (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, job_id) REFERENCES fleet_work_orders (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, reservation_id) REFERENCES fleet_part_reservations (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, request_id) REFERENCES fleet_parts_purchase_requests (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, origin_issue_id) REFERENCES fleet_stock_movements (tenant_id, branch_id, id)
);
CREATE INDEX fleet_stock_movements_job_idx ON fleet_stock_movements (tenant_id, branch_id, job_id, posted_date DESC);
CREATE INDEX fleet_stock_movements_issue_idx ON fleet_stock_movements (tenant_id, branch_id, origin_issue_id)
    WHERE origin_issue_id IS NOT NULL;

INSERT INTO fleet_stores (tenant_id, branch_id, code, name)
SELECT b.tenant_id, b.id, 'MAIN', CASE b.code
    WHEN 'DXB' THEN 'DXB Main Store' WHEN 'AUH' THEN 'AUH Workshop Store' ELSE 'Sharjah Store' END
FROM branches b JOIN tenants t ON t.id = b.tenant_id
WHERE b.active AND ((t.code = 'GULF-TRANS' AND b.code IN ('DXB','AUH'))
    OR (t.code = 'DESERT-LINE' AND b.code = 'SHJ'));

INSERT INTO fleet_spare_parts (tenant_id, branch_id, sku, description, reorder_level)
SELECT s.tenant_id, s.branch_id, q.sku, q.description, q.reorder_level
FROM fleet_stores s JOIN branches b ON (b.tenant_id, b.id) = (s.tenant_id, s.branch_id)
JOIN (VALUES
    ('DXB','VOL-OF-882','Oil filter',10),
    ('DXB','MAN-DF-119','Diesel filter',8),
    ('DXB','SCA-BP-410','Brake pad set',8),
    ('AUH','SCA-BP-410','Brake pad set',8),
    ('SHJ','BX-OF-025','Box truck oil filter',4)
) q(branch_code, sku, description, reorder_level) ON q.branch_code = b.code;

INSERT INTO fleet_stock_balances (tenant_id, branch_id, part_id, store_id, bin, on_hand, unit_cost)
SELECT p.tenant_id, p.branch_id, p.id, s.id, q.bin, q.qty, q.unit_cost
FROM fleet_spare_parts p JOIN fleet_stores s ON (s.tenant_id,s.branch_id) = (p.tenant_id,p.branch_id)
JOIN (VALUES
    ('VOL-OF-882','A-14',34,86),('MAN-DF-119','A-09',22,124),
    ('SCA-BP-410','B-02',4,680),('BX-OF-025','A-01',10,63)
) q(sku,bin,qty,unit_cost) ON q.sku = p.sku;

INSERT INTO fleet_service_schedules (tenant_id, branch_id, vehicle_id, package, due_date, workshop, bay, notes)
SELECT r.tenant_id, r.branch_id, r.id, 'OIL', CURRENT_DATE + 2, 'Main workshop', 'BAY_1', 'Sample preventive service'
FROM transport_resources r JOIN tenants t ON t.id = r.tenant_id
WHERE t.code = 'GULF-TRANS' AND r.code = 'DXB 48219';
