ALTER TABLE transport_resources
    ADD COLUMN tyre_count integer,
    ADD CONSTRAINT transport_resource_tyre_count_check CHECK (
        tyre_count IS NULL OR (
            kind IN ('VEHICLE','TRAILER')
            AND tyre_count BETWEEN 2 AND (CASE kind WHEN 'TRAILER' THEN 80 ELSE 78 END)
            AND tyre_count % 2 = 0
            AND (
                road_axles IS NULL OR
                tyre_count BETWEEN 2 * road_axles AND 4 * road_axles - (CASE kind WHEN 'TRAILER' THEN 0 ELSE 2 END)
            )
        )
    );

ALTER TABLE fleet_tyre_fitments
    DROP CONSTRAINT fleet_tyre_fitments_position_check,
    ADD CONSTRAINT fleet_tyre_fitments_position_check CHECK (
        position IN ('FRONT_LH','FRONT_RH','FRONT_LH_INNER','FRONT_RH_INNER','REAR_LH_OUTER',
                     'REAR_LH_INNER','REAR_RH_OUTER','REAR_RH_INNER','SPARE')
        OR position ~ '^AXLE_([2-9]|1[0-9]|20)_(LH|RH)(_INNER)?$'
    );

-- Add the tyre count to the existing fleet master history projection.
DROP TRIGGER tmsone_record_history ON transport_resources;
DO $$
DECLARE
    projection text;
BEGIN
    SELECT string_agg(format('($1).%I AS %I', field, field), ', ') INTO projection
    FROM unnest(string_to_array(
        'code name equipment capacity_tonnes capacity_pallets expiry_date availability ownership in_service_date acquisition_cost '
        'odometer_km vehicle_class insurance_expiry configuration qualification medical_expiry pay_basis pay_rate fleet_availability_state '
        'fuel_type cargo_volume_cbm road_height_m road_width_m road_length_m road_gross_tonnes road_axle_tonnes road_axles inside_length_cm '
        'inside_width_cm inside_height_cm door_width_cm door_height_cm licence_class shift_start shift_end default_vehicle_id tyre_count',
        ' '
    )) field;
    EXECUTE format(
        'CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OR DELETE ON public.transport_resources '
        'FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change(%L,%L,%L)',
        'RESOURCE',
        'SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch, '
        '($1).id AS _record, ($1).kind AS _kind, ' || projection || ') r',
        ''
    );
END
$$;
