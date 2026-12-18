ALTER TABLE digital_carrier_capacity
    ADD COLUMN origin_location_id uuid,
    ADD COLUMN destination_location_id uuid,
    ADD FOREIGN KEY (tenant_id,branch_id,origin_location_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD FOREIGN KEY (tenant_id,branch_id,destination_location_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD CHECK (origin_location_id<>destination_location_id);

ALTER TABLE digital_carrier_tenders
    ADD COLUMN origin_location_id uuid,
    ADD COLUMN destination_location_id uuid,
    ADD FOREIGN KEY (tenant_id,branch_id,origin_location_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    ADD FOREIGN KEY (tenant_id,branch_id,destination_location_id) REFERENCES master_data_records(tenant_id,branch_id,id);

CREATE TRIGGER tmsone_capacity_location_history
    AFTER INSERT OR UPDATE OF origin_location_id,destination_location_id ON public.digital_carrier_capacity
    FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('CARRIER',
        'SELECT to_jsonb(projected) FROM (
            SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).carrier_id AS _record,
                   ($1).origin_location_id AS origin_location_id, ($1).destination_location_id AS destination_location_id
        ) AS projected','capacity');
