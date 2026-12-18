ALTER TABLE integration_deliveries
    DROP CONSTRAINT integration_deliveries_execution_mode_check,
    ALTER COLUMN execution_mode TYPE varchar(24),
    ADD CONSTRAINT integration_deliveries_execution_mode_check
        CHECK (execution_mode IN ('PROVIDER', 'LOCAL_PREVIEW', 'LOCAL_ERP_SIMULATOR')),
    ADD CONSTRAINT integration_erp_simulator_scope
        CHECK (execution_mode <> 'LOCAL_ERP_SIMULATOR'
            OR (branch_id IS NOT NULL AND requested_by IS NOT NULL AND source_event_id IS NULL));
