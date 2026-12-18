ALTER TABLE master_data_records DROP CONSTRAINT master_data_records_kind_check;
ALTER TABLE master_data_records ADD CONSTRAINT master_data_records_kind_check
    CHECK (kind IN ('LOCATION','ZONE','LANE','CONSIGNEE','COMMODITY','HANDLING_UNIT',
      'GPS_DEVICE','CONTAINER','CHARGE_CODE','EXPENSE_CODE','MILESTONE_TEMPLATE','REASON_CODE','DOCUMENT_TYPE',
      'DEPARTMENT','MEASUREMENT_UNIT','SUPPLIER','FOREMAN','SALESPERSON','VESSEL','CONSIGNOR',
      'VEHICLE_TYPE','TRAILER_TYPE','PART_TYPE'));

ALTER TABLE transport_resources ADD COLUMN registration_profile jsonb NOT NULL DEFAULT '{}'::jsonb
    CHECK (jsonb_typeof(registration_profile)='object');
ALTER TABLE fleet_spare_parts ADD COLUMN part_type_id uuid,
    ADD FOREIGN KEY (tenant_id,branch_id,part_type_id) REFERENCES master_data_records(tenant_id,branch_id,id);
