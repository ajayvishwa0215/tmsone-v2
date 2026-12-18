CREATE TABLE fleet_cost_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    trip_id uuid,
    category varchar(24) NOT NULL CHECK (category IN ('FUEL','PARTS','LABOUR','MAINTENANCE','TYRES','OWNERSHIP','OTHER')),
    incurred_on date NOT NULL,
    amount numeric(16,2) NOT NULL CHECK (amount <> 0),
    source_type varchar(48) NOT NULL,
    source_id uuid NOT NULL,
    reference varchar(240),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,source_type,source_id,category)
);
CREATE INDEX fleet_cost_vehicle_period_idx ON fleet_cost_entries(tenant_id,branch_id,vehicle_id,incurred_on);

CREATE TABLE fleet_odometer_readings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    measured_at timestamptz NOT NULL,
    kilometres bigint NOT NULL CHECK (kilometres BETWEEN 0 AND 100000000),
    source varchar(24) NOT NULL CHECK (source IN ('OPENING','FUEL','FUEL_CARD','DRIVER_APP','WORKSHOP','MANUAL_VERIFIED')),
    reference varchar(180),
    notes varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,vehicle_id,measured_at)
);

INSERT INTO fleet_odometer_readings(tenant_id,branch_id,vehicle_id,measured_at,kilometres,source)
SELECT r.tenant_id,r.branch_id,r.id,date_trunc('day', now() AT TIME ZONE b.timezone) AT TIME ZONE b.timezone,
    r.odometer_km,'OPENING'
FROM transport_resources r JOIN branches b ON b.id=r.branch_id AND b.tenant_id=r.tenant_id
WHERE r.kind IN ('VEHICLE','TRAILER') AND r.odometer_km IS NOT NULL;

CREATE FUNCTION fleet_open_odometer() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    branch_zone text;
BEGIN
    IF NEW.kind IN ('VEHICLE','TRAILER') AND NEW.odometer_km IS NOT NULL THEN
        SELECT timezone INTO branch_zone FROM branches WHERE id=NEW.branch_id AND tenant_id=NEW.tenant_id;
        INSERT INTO fleet_odometer_readings(tenant_id,branch_id,vehicle_id,measured_at,kilometres,source)
        VALUES (NEW.tenant_id,NEW.branch_id,NEW.id,date_trunc('day',now() AT TIME ZONE branch_zone) AT TIME ZONE branch_zone,
            NEW.odometer_km,'OPENING');
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER fleet_odometer_on_registration AFTER INSERT ON transport_resources
FOR EACH ROW EXECUTE FUNCTION fleet_open_odometer();

CREATE TABLE fleet_fuel_imports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    provider varchar(120) NOT NULL,
    statement_reference varchar(120) NOT NULL,
    from_date date NOT NULL,
    to_date date NOT NULL CHECK (to_date >= from_date),
    filename varchar(180) NOT NULL,
    posted_count integer NOT NULL DEFAULT 0,
    duplicate_count integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,id)
);
CREATE UNIQUE INDEX fleet_fuel_statement_uq ON fleet_fuel_imports(tenant_id,branch_id,lower(provider),lower(statement_reference));

CREATE TABLE fleet_fuel_fills (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    trip_id uuid,
    driver_id uuid,
    import_id uuid,
    filled_at timestamptz NOT NULL,
    fuel_type varchar(12) NOT NULL CHECK (fuel_type IN ('DIESEL','PETROL','ADBLUE','OTHER')),
    fill_level varchar(12) NOT NULL CHECK (fill_level IN ('FULL','PARTIAL','UNKNOWN')),
    litres numeric(12,3) NOT NULL CHECK (litres > 0),
    price_per_litre numeric(10,4) NOT NULL CHECK (price_per_litre >= 0),
    total_amount numeric(16,2) NOT NULL CHECK (total_amount >= 0),
    odometer_km bigint NOT NULL CHECK (odometer_km BETWEEN 0 AND 100000000),
    source varchar(120) NOT NULL,
    receipt_reference varchar(120),
    notes varchar(2000),
    review_state varchar(16) CHECK (review_state IN ('ACCEPTED','INVESTIGATE')),
    review_notes varchar(2000),
    reviewed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,import_id) REFERENCES fleet_fuel_imports(tenant_id,branch_id,id)
);
CREATE UNIQUE INDEX fleet_fuel_receipt_uq ON fleet_fuel_fills(tenant_id,branch_id,vehicle_id,lower(source),lower(receipt_reference))
    WHERE receipt_reference IS NOT NULL;
CREATE INDEX fleet_fuel_vehicle_time_idx ON fleet_fuel_fills(tenant_id,branch_id,vehicle_id,filled_at);

WITH entries AS (
    INSERT INTO fleet_fuel_fills(tenant_id,branch_id,vehicle_id,filled_at,fuel_type,fill_level,litres,
        price_per_litre,total_amount,odometer_km,source,receipt_reference)
    SELECT r.tenant_id,r.branch_id,r.id,(date_trunc('day',now() AT TIME ZONE b.timezone)
        - demo.days * interval '1 day' + interval '9 hours') AT TIME ZONE b.timezone,
        'DIESEL','FULL',demo.litres,2.70,demo.litres*2.70,r.odometer_km-demo.distance,'Demo depot',demo.reference
    FROM transport_resources r JOIN branches b ON b.id=r.branch_id AND b.tenant_id=r.tenant_id
    JOIN tenants t ON t.id=r.tenant_id
    CROSS JOIN (VALUES (12,770,135,'DEMO-FUEL-01'),(7,430,125,'DEMO-FUEL-02'),(2,210,220,'DEMO-FUEL-03'))
        AS demo(days,distance,litres,reference)
    WHERE t.code='GULF-TRANS' AND b.code='DXB' AND r.code='DXB 48219' AND r.odometer_km>=770
    RETURNING *
), meters AS (
    INSERT INTO fleet_odometer_readings(tenant_id,branch_id,vehicle_id,measured_at,kilometres,source,reference)
    SELECT tenant_id,branch_id,vehicle_id,filled_at,odometer_km,'FUEL',receipt_reference FROM entries
)
INSERT INTO fleet_cost_entries(tenant_id,branch_id,vehicle_id,category,incurred_on,amount,source_type,source_id,reference)
SELECT e.tenant_id,e.branch_id,e.vehicle_id,'FUEL',(e.filled_at AT TIME ZONE b.timezone)::date,e.total_amount,
    'FUEL_TRANSACTION',e.id,e.receipt_reference
FROM entries e JOIN branches b ON b.id=e.branch_id AND b.tenant_id=e.tenant_id;

CREATE VIEW fleet_resource_readiness AS
SELECT r.tenant_id,r.branch_id,r.id AS resource_id,
    CASE conditions.reason
        WHEN 'ACTIVE_TRIP' THEN 'BUSY'
        WHEN 'BASE_STATUS' THEN r.availability
        WHEN 'WORK_ORDER' THEN 'WORKSHOP'
        WHEN 'READY' THEN 'AVAILABLE'
        ELSE 'UNAVAILABLE'
    END AS effective_availability,
    conditions.reason AS readiness_reason,
    compliance.blocking_due_on
FROM transport_resources r
JOIN branches b ON b.id=r.branch_id AND b.tenant_id=r.tenant_id
LEFT JOIN LATERAL (
    SELECT min(CASE WHEN c.status='VALID' THEN c.valid_until + 1 ELSE c.due_date END) AS blocking_due_on
    FROM fleet_compliance_records c
    WHERE (c.tenant_id,c.branch_id,c.resource_id)=(r.tenant_id,r.branch_id,r.id) AND c.blocking
      AND c.status IN ('VALID','OPEN','SCHEDULED','EVIDENCE_REQUIRED','UNDER_REVIEW')
) compliance ON true
CROSS JOIN LATERAL (
    SELECT CASE
        WHEN EXISTS (
            SELECT 1 FROM transport_trips t WHERE (t.tenant_id,t.branch_id)=(r.tenant_id,r.branch_id)
            AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
            AND r.id IN (t.vehicle_id,t.trailer_id,t.driver_id,t.helper_id)
        ) THEN 'ACTIVE_TRIP'
        WHEN r.availability <> 'AVAILABLE' THEN 'BASE_STATUS'
        WHEN EXISTS (
            SELECT 1 FROM fleet_work_orders w WHERE (w.tenant_id,w.branch_id,w.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
            AND w.blocks_dispatch AND w.status IN ('OPEN','IN_PROGRESS','WAITING_PARTS')
        ) THEN 'WORK_ORDER'
        WHEN EXISTS (
            SELECT 1 FROM fleet_tyre_fitments f JOIN fleet_tyres t
              ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.tyre_id)
            WHERE (f.tenant_id,f.branch_id,f.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
              AND f.removed_on IS NULL AND f.position <> 'SPARE'
              AND t.last_condition IN ('REPAIR','REMOVE_FROM_SERVICE')
        ) THEN 'TYRE'
        WHEN r.expiry_date < (now() AT TIME ZONE b.timezone)::date
          OR r.insurance_expiry < (now() AT TIME ZONE b.timezone)::date
          OR r.medical_expiry < (now() AT TIME ZONE b.timezone)::date THEN 'EXPIRY'
        WHEN compliance.blocking_due_on <= (now() AT TIME ZONE b.timezone)::date THEN 'COMPLIANCE'
        ELSE 'READY'
    END AS reason
) conditions;
