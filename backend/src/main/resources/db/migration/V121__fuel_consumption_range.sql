CREATE INDEX fleet_fuel_consumption_range_idx
    ON fleet_fuel_fills (tenant_id, branch_id, filled_at)
    WHERE fuel_type <> 'ADBLUE';
