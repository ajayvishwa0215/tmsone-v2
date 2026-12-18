CREATE SEQUENCE transport_order_number START 2401;
CREATE SEQUENCE transport_load_number START 5101;
CREATE SEQUENCE transport_trip_number START 8801;

CREATE TABLE transport_customers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    contact varchar(180),
    email varchar(254),
    phone varchar(40),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    UNIQUE (tenant_id, branch_id, code),
    UNIQUE (tenant_id, branch_id, id)
);

CREATE TABLE transport_resources (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    kind varchar(12) NOT NULL CHECK (kind IN ('VEHICLE', 'TRAILER', 'DRIVER')),
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    equipment varchar(25),
    capacity_tonnes numeric(12,3) CHECK (capacity_tonnes > 0),
    capacity_pallets integer CHECK (capacity_pallets > 0),
    expiry_date date,
    availability varchar(16) NOT NULL DEFAULT 'AVAILABLE'
        CHECK (availability IN ('AVAILABLE', 'UNAVAILABLE', 'WORKSHOP', 'BUSY')),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    UNIQUE (tenant_id, branch_id, kind, code),
    UNIQUE (tenant_id, branch_id, id)
);

CREATE TABLE transport_loads (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    reference varchar(32) NOT NULL DEFAULT ('LD-' || nextval('transport_load_number')),
    name varchar(180),
    vehicle_id uuid,
    equipment varchar(25),
    capacity_tonnes numeric(12,3) CHECK (capacity_tonnes > 0),
    status varchar(16) NOT NULL DEFAULT 'PLANNED' CHECK (status IN ('PLANNED','ASSIGNED','CANCELLED')),
    total_weight_tonnes numeric(16,3) NOT NULL DEFAULT 0,
    total_quantity numeric(18,3) NOT NULL DEFAULT 0,
    total_rate numeric(18,2) NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, reference),
    UNIQUE (tenant_id, branch_id, id)
);

CREATE TABLE transport_trips (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    reference varchar(32) NOT NULL DEFAULT ('TRP-' || nextval('transport_trip_number')),
    status varchar(16) NOT NULL CHECK (status IN (
        'DRAFT','PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED','CANCELLED'
    )),
    load_id uuid,
    cargo_description varchar(500),
    quantity numeric(14,3) CHECK (quantity >= 0),
    unit varchar(40),
    weight_tonnes numeric(12,3) CHECK (weight_tonnes >= 0),
    equipment varchar(25),
    rate numeric(16,2) CHECK (rate >= 0),
    vehicle_id uuid,
    trailer_id uuid,
    driver_id uuid,
    helper_id uuid,
    planned_dispatch_at timestamp,
    purpose varchar(30),
    notes varchar(4000),
    estimated_fuel numeric(16,2) NOT NULL DEFAULT 0 CHECK (estimated_fuel >= 0),
    estimated_driver_pay numeric(16,2) NOT NULL DEFAULT 0 CHECK (estimated_driver_pay >= 0),
    estimated_tolls numeric(16,2) NOT NULL DEFAULT 0 CHECK (estimated_tolls >= 0),
    estimated_other numeric(16,2) NOT NULL DEFAULT 0 CHECK (estimated_other >= 0),
    latest_eta timestamp,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, load_id) REFERENCES transport_loads (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trailer_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, driver_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, helper_id) REFERENCES transport_resources (tenant_id, branch_id, id),
    CHECK (driver_id IS DISTINCT FROM helper_id OR driver_id IS NULL),
    UNIQUE (tenant_id, branch_id, reference),
    UNIQUE (tenant_id, branch_id, id)
);
CREATE UNIQUE INDEX transport_active_trip_load_uq ON transport_trips (tenant_id, branch_id, load_id)
    WHERE load_id IS NOT NULL AND status <> 'CANCELLED';
CREATE INDEX transport_trip_scope_status_idx ON transport_trips (tenant_id, branch_id, status);

CREATE TABLE transport_orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    reference varchar(32) NOT NULL DEFAULT ('ORD-' || nextval('transport_order_number')),
    status varchar(16) NOT NULL CHECK (status IN (
        'DRAFT','BOOKED','PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED','CANCELLED'
    )),
    customer_id uuid NOT NULL,
    customer_reference varchar(120),
    pickup_location varchar(240) NOT NULL,
    delivery_location varchar(240) NOT NULL,
    pickup_at timestamp NOT NULL,
    delivery_at timestamp,
    cargo_description varchar(500) NOT NULL,
    quantity numeric(14,3) NOT NULL CHECK (quantity > 0),
    unit varchar(40) NOT NULL,
    weight_tonnes numeric(12,3) NOT NULL CHECK (weight_tonnes >= 0),
    equipment varchar(25) NOT NULL,
    service_type varchar(25) NOT NULL,
    rate numeric(16,2) NOT NULL CHECK (rate >= 0),
    pickup_contact varchar(180),
    delivery_contact varchar(180),
    priority varchar(12) NOT NULL,
    instructions varchar(4000),
    load_id uuid,
    trip_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, customer_id) REFERENCES transport_customers (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, load_id) REFERENCES transport_loads (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id),
    CHECK (delivery_at IS NULL OR delivery_at >= pickup_at),
    UNIQUE (tenant_id, branch_id, reference),
    UNIQUE (tenant_id, branch_id, id)
);
CREATE INDEX transport_order_scope_status_idx ON transport_orders (tenant_id, branch_id, status);
CREATE INDEX transport_order_load_idx ON transport_orders (tenant_id, branch_id, load_id);
CREATE INDEX transport_order_trip_idx ON transport_orders (tenant_id, branch_id, trip_id);

CREATE TABLE transport_load_orders (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    load_id uuid NOT NULL,
    order_id uuid NOT NULL,
    PRIMARY KEY (tenant_id, branch_id, load_id, order_id),
    FOREIGN KEY (tenant_id, branch_id, load_id) REFERENCES transport_loads (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, order_id) REFERENCES transport_orders (tenant_id, branch_id, id)
);

CREATE TABLE transport_trip_orders (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    order_id uuid NOT NULL,
    PRIMARY KEY (tenant_id, branch_id, trip_id, order_id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, order_id) REFERENCES transport_orders (tenant_id, branch_id, id)
);

CREATE TABLE transport_stops (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    sequence smallint NOT NULL CHECK (sequence > 0),
    type varchar(24) NOT NULL CHECK (type IN ('PICKUP','DELIVERY','WAYPOINT','BORDER_CHECKPOINT','FUEL_REST')),
    location varchar(240) NOT NULL,
    appointment_at timestamp,
    dwell_minutes integer NOT NULL DEFAULT 0 CHECK (dwell_minutes >= 0),
    load_action varchar(180),
    quantity numeric(14,3) CHECK (quantity >= 0),
    contact varchar(180),
    instructions varchar(2000),
    arrived_at timestamp,
    completed_at timestamp,
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','ARRIVED','COMPLETED')),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, trip_id, id),
    UNIQUE (tenant_id, branch_id, trip_id, sequence)
);

CREATE TABLE transport_routes (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    route_name varchar(180) NOT NULL,
    distance_km numeric(12,2) NOT NULL CHECK (distance_km > 0),
    duration_minutes integer NOT NULL CHECK (duration_minutes > 0),
    tolls numeric(16,2) NOT NULL CHECK (tolls >= 0),
    fuel numeric(16,2) NOT NULL CHECK (fuel >= 0),
    empty_km numeric(12,2) CHECK (empty_km >= 0 AND empty_km <= distance_km),
    objective varchar(40),
    PRIMARY KEY (tenant_id, branch_id, trip_id),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id)
);

CREATE TABLE transport_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    stop_id uuid,
    event_type varchar(32) NOT NULL,
    note varchar(4000),
    occurred_at timestamp NOT NULL,
    eta timestamp,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, trip_id, stop_id) REFERENCES transport_stops (tenant_id, branch_id, trip_id, id)
);
CREATE INDEX transport_event_trip_idx ON transport_events (tenant_id, branch_id, trip_id, occurred_at, created_at);

CREATE TABLE transport_pods (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    order_id uuid NOT NULL,
    receiver varchar(180) NOT NULL,
    delivered_at timestamp NOT NULL,
    condition varchar(20) NOT NULL CHECK (condition IN ('GOOD','SHORTAGE','DAMAGE','PART_DELIVERY')),
    signature varchar(24) NOT NULL CHECK (signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION','UNAVAILABLE')),
    notes varchar(4000),
    delivered_quantity numeric(14,3) CHECK (delivered_quantity >= 0),
    reference varchar(120),
    file_name varchar(160),
    content_type varchar(32),
    file_bytes bytea CHECK (octet_length(file_bytes) <= 8388608),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, branch_id, trip_id, order_id),
    FOREIGN KEY (tenant_id, branch_id, trip_id, order_id)
        REFERENCES transport_trip_orders (tenant_id, branch_id, trip_id, order_id)
);

CREATE TABLE transport_documents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    kind varchar(60) NOT NULL,
    file_name varchar(160) NOT NULL,
    content_type varchar(32) NOT NULL,
    file_bytes bytea NOT NULL CHECK (octet_length(file_bytes) <= 8388608),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, trip_id) REFERENCES transport_trips (tenant_id, branch_id, id)
);
CREATE INDEX transport_document_trip_idx ON transport_documents (tenant_id, branch_id, trip_id);

-- Sample customers and resources are kept distinct in each sample branch.
INSERT INTO transport_customers (tenant_id, branch_id, code, name, contact)
SELECT b.tenant_id, b.id, demo.code, demo.customer, demo.contact
FROM branches b
JOIN tenants t ON t.id = b.tenant_id
JOIN (VALUES
    ('GULF-TRANS','DXB','ES-01','Emirates Steel','Mariam Khalid'),
    ('GULF-TRANS','DXB','AN-02','Al Noor Building Materials','S. Prakash'),
    ('GULF-TRANS','DXB','GF-11','Gulf Foods LLC','Omar Saeed'),
    ('GULF-TRANS','AUH','AI-08','Al Ain Industrial Supplies','Sultan Nasser'),
    ('DESERT-LINE','SHJ','SL-22','Sharjah Line Trading','Noura Ali')
) AS demo(tenant_code,branch_code,code,customer,contact)
  ON t.code = demo.tenant_code AND b.code = demo.branch_code;

INSERT INTO transport_resources
    (tenant_id, branch_id, kind, code, name, equipment, capacity_tonnes, capacity_pallets, expiry_date, availability)
SELECT b.tenant_id, b.id, demo.kind, demo.code, demo.label, demo.equipment,
       demo.tonnes, demo.pallets, CURRENT_DATE + demo.days, demo.availability
FROM branches b
JOIN tenants t ON t.id = b.tenant_id
JOIN (VALUES
    ('GULF-TRANS','DXB','VEHICLE','DXB 48219','Volvo FH16','ANY',26,26,220,'AVAILABLE'),
    ('GULF-TRANS','DXB','VEHICLE','DXB 31907','Mercedes Actros','ANY',24,24,190,'AVAILABLE'),
    ('GULF-TRANS','DXB','VEHICLE','DXB 66012','MAN TGX','ANY',24,24,310,'WORKSHOP'),
    ('GULF-TRANS','DXB','TRAILER','T-104','Curtain-side','CURTAIN_SIDE',24,24,180,'AVAILABLE'),
    ('GULF-TRANS','DXB','TRAILER','T-088','Reefer','REEFER',22,20,180,'AVAILABLE'),
    ('GULF-TRANS','DXB','TRAILER','T-091','Flatbed','FLATBED',26,26,180,'AVAILABLE'),
    ('GULF-TRANS','DXB','TRAILER','T-126','Tanker','TANKER',28,NULL,180,'AVAILABLE'),
    ('GULF-TRANS','DXB','DRIVER','DRV-104','A. Rahman',NULL,NULL,NULL,180,'AVAILABLE'),
    ('GULF-TRANS','DXB','DRIVER','DRV-105','M. Joseph',NULL,NULL,NULL,14,'AVAILABLE'),
    ('GULF-TRANS','DXB','DRIVER','DRV-106','S. Nair',NULL,NULL,NULL,250,'AVAILABLE'),
    ('GULF-TRANS','AUH','VEHICLE','AUH 77541','Scania R500','FLATBED',26,26,190,'AVAILABLE'),
    ('GULF-TRANS','AUH','DRIVER','DRV-107','H. Ali',NULL,NULL,NULL,180,'AVAILABLE'),
    ('DESERT-LINE','SHJ','VEHICLE','SHJ 48175','Isuzu box truck','BOX_TRUCK',10,12,190,'AVAILABLE'),
    ('DESERT-LINE','SHJ','DRIVER','DRV-201','F. Khan',NULL,NULL,NULL,180,'AVAILABLE')
) AS demo(tenant_code,branch_code,kind,code,label,equipment,tonnes,pallets,days,availability)
  ON t.code = demo.tenant_code AND b.code = demo.branch_code;

INSERT INTO transport_orders
    (tenant_id,branch_id,status,customer_id,customer_reference,pickup_location,delivery_location,pickup_at,
     delivery_at,cargo_description,quantity,unit,weight_tonnes,equipment,service_type,rate,pickup_contact,priority,instructions)
SELECT c.tenant_id,c.branch_id,'BOOKED',c.id,demo.po,demo.origin,demo.destination,
       date_trunc('day', now() AT TIME ZONE 'Asia/Dubai') + interval '1 day' + demo.window_h * interval '1 hour',
       date_trunc('day', now() AT TIME ZONE 'Asia/Dubai') + interval '1 day' + (demo.window_h + 8) * interval '1 hour',
       demo.cargo,demo.quantity,'PALLET',demo.weight,demo.equipment,'STANDARD',demo.rate,c.contact,demo.priority,
       'Check in at the transport gate before loading.'
FROM transport_customers c
JOIN (VALUES
    ('ES-01','ES-PO-2407','Jebel Ali','Al Ain','Steel components',8,8.5,'FLATBED',5800,'STANDARD',6),
    ('AN-02','AN-PO-2408','Jebel Ali','Dubai Industrial City','Building materials',6,5.5,'FLATBED',3400,'HIGH',6),
    ('GF-11','GF-PO-2406','Dubai South','Sharjah','Refrigerated goods',12,7.0,'REEFER',4200,'CRITICAL',8),
    ('AI-08','AI-PO-2488','Mussafah','Al Ain','Industrial fittings',10,8.0,'FLATBED',3800,'STANDARD',7),
    ('SL-22','SL-PO-2401','Sharjah Industrial Area','Dubai South','Retail supplies',6,4.0,'BOX_TRUCK',2600,'STANDARD',8)
) AS demo(code,po,origin,destination,cargo,quantity,weight,equipment,rate,priority,window_h) ON c.code=demo.code;
