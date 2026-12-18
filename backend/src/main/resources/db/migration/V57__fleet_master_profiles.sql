ALTER TABLE transport_resources
  ADD COLUMN fuel_type varchar(12) CHECK (fuel_type IN ('DIESEL','PETROL','ELECTRIC','HYBRID','CNG','OTHER')),
  ADD COLUMN cargo_volume_cbm numeric(8,3) CHECK (cargo_volume_cbm > 0),
  ADD COLUMN road_height_m numeric(5,2) CHECK (road_height_m BETWEEN .5 AND 10),
  ADD COLUMN road_width_m numeric(5,2) CHECK (road_width_m BETWEEN .5 AND 8),
  ADD COLUMN road_length_m numeric(5,2) CHECK (road_length_m BETWEEN 1 AND 40),
  ADD COLUMN road_gross_tonnes numeric(5,2) CHECK (road_gross_tonnes BETWEEN 1 AND 100),
  ADD COLUMN road_axle_tonnes numeric(5,2) CHECK (road_axle_tonnes BETWEEN .5 AND 40),
  ADD COLUMN road_axles smallint CHECK (road_axles BETWEEN 2 AND 20),
  ADD COLUMN inside_length_cm smallint CHECK (inside_length_cm BETWEEN 1 AND 1700),
  ADD COLUMN inside_width_cm smallint CHECK (inside_width_cm BETWEEN 1 AND 300),
  ADD COLUMN inside_height_cm smallint CHECK (inside_height_cm BETWEEN 1 AND 380),
  ADD COLUMN door_width_cm smallint CHECK (door_width_cm BETWEEN 1 AND 300 AND door_width_cm <= inside_width_cm),
  ADD COLUMN door_height_cm smallint CHECK (door_height_cm BETWEEN 1 AND 380 AND door_height_cm <= inside_height_cm),
  ADD COLUMN licence_class varchar(12) CHECK (licence_class IN ('LIGHT','HEAVY','OTHER')),
  ADD COLUMN shift_start time(0),
  ADD COLUMN shift_end time(0),
  ADD COLUMN default_vehicle_id uuid,
  ADD CONSTRAINT driver_shift_pair CHECK ((shift_start IS NULL AND shift_end IS NULL) OR
      (shift_start IS NOT NULL AND shift_end IS NOT NULL AND shift_start <> shift_end)),
  ADD CONSTRAINT driver_default_vehicle_branch_fk FOREIGN KEY (tenant_id,branch_id,default_vehicle_id)
      REFERENCES transport_resources(tenant_id,branch_id,id);

CREATE UNIQUE INDEX master_gps_imei_unique ON master_data_records (tenant_id, (details->>'imei'))
    WHERE kind='GPS_DEVICE' AND nullif(details->>'imei','') IS NOT NULL;

CREATE TABLE integration_gps_device_assignments (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    device_id uuid NOT NULL REFERENCES master_data_records(id),
    device_version integer NOT NULL,
    vehicle_id uuid,
    connector_id uuid,
    active boolean NOT NULL,
    assigned_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    assigned_by uuid NOT NULL REFERENCES app_users(id),
    PRIMARY KEY (tenant_id,branch_id,device_id,device_version),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,connector_id) REFERENCES integration_connectors(tenant_id,branch_id,id)
);

CREATE FUNCTION tmsone_record_gps_assignment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.kind <> 'GPS_DEVICE' THEN RETURN NEW; END IF;
    IF TG_OP = 'UPDATE' THEN
        IF OLD.active=NEW.active AND (OLD.details->>'vehicleId') IS NOT DISTINCT FROM (NEW.details->>'vehicleId')
            AND (OLD.details->>'connectorId') IS NOT DISTINCT FROM (NEW.details->>'connectorId') THEN
            RETURN NEW;
        END IF;
    END IF;
    INSERT INTO integration_gps_device_assignments(tenant_id,branch_id,device_id,device_version,vehicle_id,connector_id,active,assigned_by)
    VALUES (NEW.tenant_id,NEW.branch_id,NEW.id,NEW.version,nullif(NEW.details->>'vehicleId','')::uuid,
        nullif(NEW.details->>'connectorId','')::uuid,NEW.active,NEW.updated_by);
    RETURN NEW;
END;
$$;

CREATE TRIGGER master_gps_assignment_history AFTER INSERT OR UPDATE ON master_data_records
  FOR EACH ROW EXECUTE FUNCTION tmsone_record_gps_assignment();

ALTER TABLE integration_gps_vehicle_positions ADD COLUMN device_id uuid REFERENCES master_data_records(id);

ALTER TABLE transport_trips
    ADD COLUMN container_id uuid,
    ADD COLUMN container_code varchar(40),
    ADD COLUMN container_name varchar(180),
    ADD COLUMN container_version integer,
    ADD COLUMN container_size_ft smallint,
    ADD COLUMN container_type varchar(20),
    ADD COLUMN container_tare_tonnes numeric(10,3),
    ADD COLUMN container_payload_tonnes numeric(10,3),
    ADD COLUMN container_trailer_id uuid,
    ADD CONSTRAINT transport_trip_container_fk FOREIGN KEY (tenant_id,branch_id,container_id)
        REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD CONSTRAINT transport_trip_container_trailer_fk FOREIGN KEY (tenant_id,branch_id,container_trailer_id)
        REFERENCES transport_resources(tenant_id,branch_id,id);

CREATE INDEX transport_active_container_idx ON transport_trips (tenant_id,branch_id,container_id)
    WHERE container_id IS NOT NULL AND status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED');

SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON integration_gps_device_assignments FROM tmsone_app;
    END IF;
END;
$$;
