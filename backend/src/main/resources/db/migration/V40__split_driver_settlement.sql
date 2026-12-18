ALTER TABLE transport_carrier_recoveries
    ADD CONSTRAINT transport_carrier_recoveries_scoped_trip_unique UNIQUE (tenant_id,branch_id,trip_id,id);

ALTER TABLE commercial_settlements
    ADD COLUMN driver_split_basis varchar(16) CHECK (driver_split_basis IN ('ALLOCATED_FIXED','ACTUAL_METERED')),
    ADD COLUMN driver_assignment_evidence jsonb,
    ADD COLUMN carrier_recovery_id uuid,
    ADD CONSTRAINT commercial_settlement_carrier_recovery_fk
        FOREIGN KEY (tenant_id,branch_id,trip_id,carrier_recovery_id)
            REFERENCES transport_carrier_recoveries(tenant_id,branch_id,trip_id,id),
    ADD CONSTRAINT commercial_settlement_recovery_carrier_ck CHECK (carrier_recovery_id IS NULL OR payee_type='CARRIER');

ALTER TABLE commercial_settlements ADD CONSTRAINT commercial_driver_split_evidence_ck CHECK (
    driver_split_basis IS NULL OR (
        payee_type='DRIVER' AND vehicle_id IS NOT NULL
        AND source_reference IS NOT NULL AND length(btrim(source_reference))>0
        AND notes IS NOT NULL AND length(btrim(notes))>0
        AND driver_assignment_evidence IS NOT NULL
        AND jsonb_typeof(driver_assignment_evidence)='array'
        AND (driver_split_basis='ALLOCATED_FIXED' AND pay_basis='FIXED' AND units=1
            OR driver_split_basis='ACTUAL_METERED' AND pay_basis IN ('PER_KM','HOURLY','PER_DAY'))
    )
);

CREATE INDEX transport_assignment_changes_trip_timeline_idx
    ON transport_assignment_changes(tenant_id,branch_id,trip_id,created_at,id);

CREATE UNIQUE INDEX commercial_active_carrier_recovery_settlement_idx
    ON commercial_settlements (tenant_id,branch_id,carrier_recovery_id)
    WHERE status<>'VOID' AND carrier_recovery_id IS NOT NULL;
