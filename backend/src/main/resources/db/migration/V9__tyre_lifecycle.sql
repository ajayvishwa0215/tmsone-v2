CREATE TABLE fleet_tyres (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    serial varchar(60) NOT NULL,
    brand_model varchar(180) NOT NULL,
    tyre_size varchar(90) NOT NULL,
    purchased_on date NOT NULL,
    purchase_cost numeric(14,2) CHECK (purchase_cost >= 0),
    initial_tread_mm numeric(6,2) NOT NULL CHECK (initial_tread_mm BETWEEN 0 AND 60),
    last_tread_mm numeric(6,2) NOT NULL CHECK (last_tread_mm BETWEEN 0 AND 60),
    supplier varchar(180),
    store_location varchar(120),
    status varchar(16) NOT NULL DEFAULT 'IN_STOCK' CHECK (status IN ('IN_STOCK','FITTED','RETREAD','DISPOSED')),
    last_condition varchar(24) CHECK (last_condition IN ('GOOD','MONITOR','REPAIR','REMOVE_FROM_SERVICE')),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches(tenant_id, id),
    UNIQUE (tenant_id, serial),
    UNIQUE (tenant_id, branch_id, id)
);

CREATE TABLE fleet_tyre_fitments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tyre_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    position varchar(24) NOT NULL CHECK (position IN ('FRONT_LH','FRONT_RH','REAR_LH_OUTER',
        'REAR_LH_INNER','REAR_RH_OUTER','REAR_RH_INNER','AXLE_2_LH','AXLE_2_RH','AXLE_3_LH','AXLE_3_RH','SPARE')),
    mounted_on date NOT NULL,
    mounted_odometer_km bigint NOT NULL CHECK (mounted_odometer_km >= 0),
    observed_odometer_km bigint NOT NULL CHECK (observed_odometer_km >= mounted_odometer_km),
    removed_on date,
    removed_odometer_km bigint,
    CHECK ((removed_on IS NULL AND removed_odometer_km IS NULL) OR
        (removed_on IS NOT NULL AND removed_odometer_km IS NOT NULL
            AND removed_on >= mounted_on AND removed_odometer_km >= observed_odometer_km)),
    FOREIGN KEY (tenant_id, branch_id, tyre_id) REFERENCES fleet_tyres(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources(tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id)
);
CREATE UNIQUE INDEX fleet_tyre_fitment_active_tyre_idx ON fleet_tyre_fitments(tenant_id, branch_id, tyre_id) WHERE removed_on IS NULL;
CREATE UNIQUE INDEX fleet_tyre_fitment_active_wheel_idx ON fleet_tyre_fitments(tenant_id, branch_id, vehicle_id, position) WHERE removed_on IS NULL;
CREATE INDEX fleet_tyre_fitment_history_idx ON fleet_tyre_fitments(tenant_id, branch_id, tyre_id, mounted_on);

CREATE TABLE fleet_tyre_inspections (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tyre_id uuid NOT NULL,
    fitment_id uuid,
    inspected_on date NOT NULL,
    tread_mm numeric(6,2) NOT NULL CHECK (tread_mm BETWEEN 0 AND 60),
    pressure_psi numeric(6,2) NOT NULL CHECK (pressure_psi BETWEEN 0 AND 400),
    condition varchar(24) NOT NULL CHECK (condition IN ('GOOD','MONITOR','REPAIR','REMOVE_FROM_SERVICE')),
    inspector varchar(180) NOT NULL,
    observed_odometer_km bigint CHECK (observed_odometer_km >= 0),
    next_inspection_on date NOT NULL CHECK (next_inspection_on >= inspected_on),
    notes varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, tyre_id) REFERENCES fleet_tyres(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, fitment_id) REFERENCES fleet_tyre_fitments(tenant_id, branch_id, id)
);
CREATE INDEX fleet_tyre_inspection_history_idx ON fleet_tyre_inspections(tenant_id, branch_id, tyre_id, inspected_on DESC, created_at DESC);

CREATE TABLE fleet_tyre_retreads (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tyre_id uuid NOT NULL,
    attributed_vehicle_id uuid,
    removed_fitment_id uuid,
    sent_on date NOT NULL,
    expected_on date CHECK (expected_on >= sent_on),
    supplier varchar(180) NOT NULL,
    pattern varchar(120) NOT NULL,
    tread_mm numeric(6,2) NOT NULL CHECK (tread_mm BETWEEN 0 AND 60),
    quoted_cost numeric(14,2) NOT NULL CHECK (quoted_cost >= 0),
    notes varchar(2000),
    returned_on date CHECK (returned_on >= sent_on),
    actual_cost numeric(14,2) CHECK (actual_cost >= 0),
    returned_tread_mm numeric(6,2) CHECK (returned_tread_mm BETWEEN 0 AND 60),
    receipt_reference varchar(120),
    CHECK ((returned_on IS NULL AND actual_cost IS NULL AND returned_tread_mm IS NULL) OR
        (returned_on IS NOT NULL AND actual_cost IS NOT NULL AND returned_tread_mm IS NOT NULL)),
    FOREIGN KEY (tenant_id, branch_id, tyre_id) REFERENCES fleet_tyres(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, attributed_vehicle_id) REFERENCES transport_resources(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, removed_fitment_id) REFERENCES fleet_tyre_fitments(tenant_id, branch_id, id)
);
CREATE UNIQUE INDEX fleet_tyre_retread_open_idx ON fleet_tyre_retreads(tenant_id, branch_id, tyre_id) WHERE returned_on IS NULL;
CREATE INDEX fleet_tyre_retread_history_idx ON fleet_tyre_retreads(tenant_id, branch_id, tyre_id, sent_on DESC);

CREATE TABLE fleet_tyre_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tyre_id uuid NOT NULL,
    vehicle_id uuid,
    position varchar(24),
    action varchar(40) NOT NULL,
    event_on date NOT NULL,
    reason varchar(180),
    notes varchar(2000),
    actor_id uuid REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, tyre_id) REFERENCES fleet_tyres(tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, vehicle_id) REFERENCES transport_resources(tenant_id, branch_id, id)
);
CREATE INDEX fleet_tyre_event_history_idx ON fleet_tyre_events(tenant_id, branch_id, tyre_id, event_on DESC, created_at DESC);

-- Carry demonstration serials and fitments from the prototype. Opening purchase prices are unknown.
WITH target_branch AS (
    SELECT b.id,b.tenant_id FROM branches b JOIN tenants t ON t.id=b.tenant_id
    WHERE t.code='GULF-TRANS' AND b.code='DXB'
)
INSERT INTO fleet_tyres (tenant_id,branch_id,serial,brand_model,tyre_size,purchased_on,initial_tread_mm,
                         last_tread_mm,supplier,store_location,status,last_condition)
SELECT b.tenant_id,b.id,v.serial,v.brand,'315/80 R22.5',CURRENT_DATE-v.days,15.0,v.tread,v.supplier,
    'DXB Main Store · Rack A3',v.status,v.condition
FROM target_branch b CROSS JOIN (VALUES
    ('TY-89201','Michelin X Multi',120,7.2,'UAE Tyre Supply','FITTED','GOOD'),
    ('TY-89214','Bridgestone R249',90,5.1,'Gulf Commercial Tyres','FITTED','MONITOR'),
    ('TY-89177','Michelin X Multi',10,15.0,'UAE Tyre Supply','IN_STOCK',NULL)
) v(serial,brand,days,tread,supplier,status,condition);

INSERT INTO fleet_tyre_fitments (tenant_id,branch_id,tyre_id,vehicle_id,position,mounted_on,mounted_odometer_km,observed_odometer_km)
SELECT t.tenant_id,t.branch_id,t.id,r.id,v.position,CURRENT_DATE-v.days,
       greatest(coalesce(r.odometer_km,0) - v.distance,0),coalesce(r.odometer_km,0)
FROM fleet_tyres t JOIN (VALUES
    ('TY-89201','DXB 48219','FRONT_LH',80,8100),
    ('TY-89214','DXB 31907','REAR_RH_OUTER',60,5600)
) v(serial,code,position,days,distance) ON v.serial=t.serial
JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.code)=(t.tenant_id,t.branch_id,v.code) AND r.kind='VEHICLE';

INSERT INTO fleet_tyre_inspections (tenant_id,branch_id,tyre_id,fitment_id,inspected_on,tread_mm,pressure_psi,
                                    condition,inspector,observed_odometer_km,next_inspection_on,notes)
SELECT t.tenant_id,t.branch_id,t.id,f.id,CURRENT_DATE-v.days,t.last_tread_mm,v.psi,t.last_condition,
       'DXB Tyre Desk',f.observed_odometer_km,CURRENT_DATE-v.days+30,'Opening inspection from the demonstration fleet.'
FROM fleet_tyres t JOIN fleet_tyre_fitments f ON (f.tenant_id,f.branch_id,f.tyre_id)=(t.tenant_id,t.branch_id,t.id)
JOIN (VALUES ('TY-89201',12,105.0),('TY-89214',36,98.0)) v(serial,days,psi) ON v.serial=t.serial;
