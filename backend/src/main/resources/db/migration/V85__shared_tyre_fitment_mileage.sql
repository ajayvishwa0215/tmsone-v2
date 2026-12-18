CREATE VIEW fleet_tyre_fitment_mileage WITH (security_invoker=true) AS
SELECT f.tenant_id,f.branch_id,f.id,f.tyre_id,f.vehicle_id,
       CASE WHEN f.position='SPARE' THEN 0 ELSE
           coalesce(f.removed_odometer_km,greatest(r.odometer_km,f.observed_odometer_km))-f.mounted_odometer_km
       END AS km
FROM fleet_tyre_fitments f
JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        GRANT SELECT ON fleet_tyre_fitment_mileage TO tmsone_app;
    END IF;
END;
$$;
