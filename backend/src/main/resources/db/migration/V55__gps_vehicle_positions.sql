CREATE TABLE integration_gps_vehicle_positions (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    connector_id uuid NOT NULL,
    observed_at timestamptz NOT NULL,
    applied_at timestamptz NOT NULL DEFAULT now(),
    latitude numeric(10,8) NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude numeric(11,8) NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    speed_kph numeric(6,3) CHECK (speed_kph BETWEEN 0 AND 400),
    heading_degrees numeric(6,3) CHECK (heading_degrees >= 0 AND heading_degrees < 360),
    PRIMARY KEY (tenant_id,branch_id,vehicle_id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,connector_id) REFERENCES integration_connectors(tenant_id,branch_id,id)
);

CREATE INDEX integration_gps_recent_branch_idx
    ON integration_gps_vehicle_positions(tenant_id,branch_id,observed_at DESC,vehicle_id);

SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE DELETE, TRUNCATE ON integration_gps_vehicle_positions FROM tmsone_app;
    END IF;
END;
$$;
