-- Daily measured evidence is separate from fuel purchases, manual availability and the live GPS position.
CREATE TABLE fleet_performance_daily (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid,
    driver_id uuid,
    observed_on date NOT NULL,
    source varchar(8) NOT NULL CHECK (source IN ('RECORDED', 'SAMPLE')),
    engine_seconds integer CHECK (engine_seconds BETWEEN 0 AND 86400),
    idle_seconds integer CHECK (idle_seconds BETWEEN 0 AND 86400),
    distance_km numeric(12,3) CHECK (distance_km >= 0),
    fuel_litres numeric(12,3) CHECK (fuel_litres >= 0),
    latest_speed_kph numeric(6,3) CHECK (latest_speed_kph BETWEEN 0 AND 400),
    duty_minutes integer CHECK (duty_minutes BETWEEN 0 AND 1440),
    duty_limit_minutes integer CHECK (duty_limit_minutes BETWEEN 1 AND 1440),
    driving_events_observed boolean NOT NULL DEFAULT false,
    traffic_observed boolean NOT NULL DEFAULT false,
    CHECK (vehicle_id IS NOT NULL OR driver_id IS NOT NULL),
    CHECK (idle_seconds <= engine_seconds),
    CHECK ((duty_minutes IS NULL) = (duty_limit_minutes IS NULL)),
    CHECK (driver_id IS NOT NULL OR (duty_minutes IS NULL AND NOT traffic_observed)),
    CHECK (num_nonnulls(engine_seconds, idle_seconds, distance_km, fuel_litres, latest_speed_kph, duty_minutes) > 0
        OR driving_events_observed OR traffic_observed),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches (tenant_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    UNIQUE NULLS NOT DISTINCT (tenant_id,branch_id,vehicle_id,driver_id,observed_on,source)
);

CREATE UNIQUE INDEX fleet_performance_duty_day_idx
    ON fleet_performance_daily(tenant_id,branch_id,driver_id,observed_on,source)
    WHERE duty_minutes IS NOT NULL;
CREATE INDEX fleet_performance_daily_vehicle_idx
    ON fleet_performance_daily(tenant_id,branch_id,vehicle_id,observed_on) WHERE vehicle_id IS NOT NULL;
CREATE INDEX fleet_performance_daily_driver_idx
    ON fleet_performance_daily(tenant_id,branch_id,driver_id,observed_on) WHERE driver_id IS NOT NULL;

CREATE TABLE fleet_performance_events (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid,
    driver_id uuid,
    occurred_at timestamptz NOT NULL,
    event_type varchar(24) NOT NULL CHECK (event_type IN (
        'SPEEDING','HARSH_BRAKING','HARSH_ACCELERATION','HARSH_CORNERING','FOLLOWING_DISTANCE',
        'TRAFFIC_VIOLATION','ROUTE_DEVIATION','GEOFENCE_DEVIATION','DUTY_LIMIT'
    )),
    source varchar(8) NOT NULL CHECK (source IN ('RECORDED', 'SAMPLE')),
    reference varchar(120) NOT NULL CHECK (btrim(reference) <> ''),
    location varchar(240) CHECK (btrim(location) <> ''),
    observed_speed_kph numeric(6,3) CHECK (observed_speed_kph BETWEEN 0 AND 400),
    speed_limit_kph numeric(6,3) CHECK (speed_limit_kph > 0 AND speed_limit_kph <= 400),
    CHECK (vehicle_id IS NOT NULL OR driver_id IS NOT NULL),
    CHECK (driver_id IS NOT NULL OR event_type NOT IN ('TRAFFIC_VIOLATION','DUTY_LIMIT')),
    CHECK (event_type <> 'SPEEDING' OR (
        observed_speed_kph IS NOT NULL AND speed_limit_kph IS NOT NULL AND observed_speed_kph > speed_limit_kph
    )),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches (tenant_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    PRIMARY KEY (tenant_id,branch_id,reference)
);

CREATE INDEX fleet_performance_events_vehicle_idx
    ON fleet_performance_events(tenant_id,branch_id,vehicle_id,occurred_at DESC) WHERE vehicle_id IS NOT NULL;
CREATE INDEX fleet_performance_events_driver_idx
    ON fleet_performance_events(tenant_id,branch_id,driver_id,occurred_at DESC) WHERE driver_id IS NOT NULL;

SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE ALL ON fleet_performance_daily, fleet_performance_events FROM tmsone_app;
        GRANT SELECT ON fleet_performance_daily, fleet_performance_events TO tmsone_app;
    END IF;
END;
$$;
