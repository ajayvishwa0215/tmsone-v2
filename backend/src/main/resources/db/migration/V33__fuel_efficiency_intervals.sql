CREATE VIEW fleet_fuel_efficiency_history WITH (security_invoker = true) AS
WITH ordered AS (
    SELECT f.*,
        row_number() OVER history AS reading_no,
        sum(f.litres) OVER history AS total_litres,
        lag(f.odometer_km) OVER history AS previous_km
    FROM fleet_fuel_fills f
    WINDOW history AS (
        PARTITION BY f.tenant_id, f.branch_id, f.vehicle_id, f.fuel_type
        ORDER BY f.filled_at, f.created_at, f.id ROWS UNBOUNDED PRECEDING
    )
), boundaries AS (
    SELECT f.*,
        max(reading_no) FILTER (WHERE fill_level IN ('FULL','UNKNOWN')) OVER previous_rows AS boundary_no,
        count(*) FILTER (WHERE odometer_km < previous_km) OVER history AS odometer_drops
    FROM ordered f
    WINDOW history AS (
        PARTITION BY tenant_id, branch_id, vehicle_id, fuel_type ORDER BY reading_no ROWS UNBOUNDED PRECEDING
    ), previous_rows AS (
        PARTITION BY tenant_id, branch_id, vehicle_id, fuel_type ORDER BY reading_no
        ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
    )
), intervals AS (
    SELECT f.*,
        f.fill_level = 'FULL' AND f.fuel_type IN ('DIESEL','PETROL')
            AND coalesce(b.fill_level = 'FULL', false) AS comparable,
        f.odometer_km - b.odometer_km AS interval_km,
        f.total_litres - b.total_litres AS interval_litres,
        coalesce(f.odometer_drops > b.odometer_drops, false) AS meter_decreased
    FROM boundaries f
    LEFT JOIN boundaries b
        ON (b.tenant_id,b.branch_id,b.vehicle_id,b.fuel_type,b.reading_no) =
           (f.tenant_id,f.branch_id,f.vehicle_id,f.fuel_type,f.boundary_no)
)
SELECT f.*,
    CASE WHEN comparable AND interval_km > 0 AND NOT meter_decreased
        THEN round(interval_km / nullif(interval_litres, 0), 2) END AS efficiency,
    comparable AND (interval_km <= 0 OR meter_decreased OR
        round(interval_km / nullif(interval_litres, 0), 2) NOT BETWEEN 1.20 AND 8.00) AS efficiency_variance
FROM intervals f;
