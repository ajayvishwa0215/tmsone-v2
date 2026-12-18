ALTER TABLE commercial_rate_versions
    ADD COLUMN IF NOT EXISTS lane_id uuid,
    ADD COLUMN IF NOT EXISTS origin_zone_id uuid,
    ADD COLUMN IF NOT EXISTS destination_zone_id uuid,
    ADD COLUMN IF NOT EXISTS minimum_tonnes numeric(12,3),
    ADD COLUMN IF NOT EXISTS below_tonnes numeric(12,3),
    ADD CONSTRAINT commercial_rate_lane_master_fk
        FOREIGN KEY (tenant_id,branch_id,lane_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD CONSTRAINT commercial_rate_origin_zone_master_fk
        FOREIGN KEY (tenant_id,branch_id,origin_zone_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD CONSTRAINT commercial_rate_destination_zone_master_fk
        FOREIGN KEY (tenant_id,branch_id,destination_zone_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD CONSTRAINT commercial_rate_zone_pair CHECK ((origin_zone_id IS NULL) = (destination_zone_id IS NULL)),
    ADD CONSTRAINT commercial_rate_saved_selector CHECK (lane_id IS NULL OR origin_zone_id IS NULL),
    ADD CONSTRAINT commercial_rate_minimum_weight CHECK (minimum_tonnes IS NULL OR minimum_tonnes >= 0),
    ADD CONSTRAINT commercial_rate_upper_weight CHECK (below_tonnes IS NULL OR below_tonnes > coalesce(minimum_tonnes,0));
