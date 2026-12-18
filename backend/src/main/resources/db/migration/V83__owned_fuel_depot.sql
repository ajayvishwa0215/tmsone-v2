CREATE TABLE fleet_fuel_tanks (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    location varchar(180),
    fuel_type varchar(12) NOT NULL CHECK (fuel_type IN ('DIESEL','PETROL','ADBLUE','OTHER')),
    capacity_litres numeric(12,3) NOT NULL CHECK (capacity_litres > 0),
    stock_litres numeric(12,3) NOT NULL DEFAULT 0 CHECK (stock_litres >= 0 AND stock_litres <= capacity_litres),
    average_unit_cost numeric(10,4) CHECK (average_unit_cost >= 0),
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 0,
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,code),
    CHECK (stock_litres = 0 OR average_unit_cost IS NOT NULL)
);

CREATE TABLE fleet_fuel_pumps (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tank_id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    meter_litres numeric(15,3) NOT NULL CHECK (meter_litres >= 0),
    active boolean NOT NULL DEFAULT true,
    version bigint NOT NULL DEFAULT 0,
    FOREIGN KEY (tenant_id,branch_id,tank_id) REFERENCES fleet_fuel_tanks(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,tank_id,id),
    UNIQUE (tenant_id,branch_id,code)
);

ALTER TABLE fleet_fuel_fills
    ADD CONSTRAINT fleet_fuel_fill_scope_key UNIQUE (tenant_id,branch_id,id);

CREATE TABLE fleet_fuel_depot_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tank_id uuid NOT NULL,
    pump_id uuid,
    event_type varchar(24) NOT NULL CHECK (event_type IN ('RECEIPT','ISSUE','STOCK_RECONCILIATION','METER_RECONCILIATION')),
    occurred_at timestamptz NOT NULL,
    reference varchar(100) NOT NULL,
    request_id uuid NOT NULL,
    fingerprint char(64) NOT NULL,
    quantity_delta numeric(12,3) NOT NULL,
    before_litres numeric(12,3) NOT NULL CHECK (before_litres >= 0),
    after_litres numeric(12,3) NOT NULL CHECK (after_litres >= 0),
    before_meter_litres numeric(15,3),
    after_meter_litres numeric(15,3),
    unit_price numeric(10,4) CHECK (unit_price >= 0),
    value_amount numeric(16,2) NOT NULL,
    vehicle_id uuid,
    driver_id uuid,
    trip_id uuid,
    fill_id uuid UNIQUE,
    notes varchar(2000),
    actor_id uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,tank_id) REFERENCES fleet_fuel_tanks(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,tank_id,pump_id) REFERENCES fleet_fuel_pumps(tenant_id,branch_id,tank_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,fill_id) REFERENCES fleet_fuel_fills(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,request_id),
    CHECK (after_litres = before_litres + quantity_delta),
    CHECK ((event_type = 'ISSUE') = (vehicle_id IS NOT NULL AND fill_id IS NOT NULL)),
    CHECK (event_type = 'ISSUE' OR (vehicle_id IS NULL AND driver_id IS NULL AND trip_id IS NULL AND fill_id IS NULL)),
    CHECK ((event_type IN ('ISSUE','METER_RECONCILIATION')) = (pump_id IS NOT NULL)),
    CHECK ((pump_id IS NULL AND before_meter_litres IS NULL AND after_meter_litres IS NULL)
        OR (pump_id IS NOT NULL AND before_meter_litres IS NOT NULL AND after_meter_litres IS NOT NULL
            AND before_meter_litres >= 0 AND after_meter_litres >= before_meter_litres)),
    CHECK (event_type <> 'ISSUE' OR (quantity_delta < 0 AND unit_price IS NOT NULL
        AND after_meter_litres - before_meter_litres = -quantity_delta)),
    CHECK (event_type <> 'RECEIPT' OR (quantity_delta > 0 AND unit_price IS NOT NULL)),
    CHECK (event_type <> 'METER_RECONCILIATION' OR (quantity_delta = 0 AND unit_price IS NULL)),
    CHECK (value_amount = round(quantity_delta * coalesce(unit_price,0),2))
);

CREATE UNIQUE INDEX fleet_fuel_depot_event_reference_idx
    ON fleet_fuel_depot_events (tenant_id,branch_id,tank_id,event_type,lower(reference));
CREATE INDEX fleet_fuel_depot_activity_idx
    ON fleet_fuel_depot_events (tenant_id,branch_id,occurred_at DESC,created_at DESC,id);
CREATE INDEX fleet_fuel_depot_tank_activity_idx
    ON fleet_fuel_depot_events (tenant_id,branch_id,tank_id,occurred_at DESC);

CREATE FUNCTION tmsone_prevent_fuel_depot_event_change() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    RAISE EXCEPTION 'Posted fuel depot history is immutable' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER tmsone_fuel_depot_immutable
    BEFORE UPDATE OR DELETE ON fleet_fuel_depot_events
    FOR EACH ROW EXECUTE FUNCTION tmsone_prevent_fuel_depot_event_change();

SELECT tmsone_apply_branch_policies();
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        GRANT SELECT, INSERT, UPDATE ON fleet_fuel_tanks, fleet_fuel_pumps TO tmsone_app;
        REVOKE DELETE, TRUNCATE ON fleet_fuel_tanks, fleet_fuel_pumps FROM tmsone_app;
        GRANT SELECT, INSERT ON fleet_fuel_depot_events TO tmsone_app;
        REVOKE UPDATE, DELETE, TRUNCATE ON fleet_fuel_depot_events FROM tmsone_app;
    END IF;
END;
$$;
