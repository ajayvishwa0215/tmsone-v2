ALTER TABLE integration_deliveries
    ADD COLUMN automatic_retry_count smallint NOT NULL DEFAULT 0 CHECK (automatic_retry_count BETWEEN 0 AND 3),
    ADD COLUMN simulated_timeouts_remaining smallint NOT NULL DEFAULT 0 CHECK (simulated_timeouts_remaining BETWEEN 0 AND 3),
    ADD CONSTRAINT integration_simulator_retry_state CHECK (
        execution_mode <> 'LOCAL_ERP_SIMULATOR'
        OR (status = 'RETRY' AND next_attempt_at IS NOT NULL AND automatic_retry_count < 3)
        OR (status <> 'RETRY' AND next_attempt_at IS NULL AND simulated_timeouts_remaining = 0)
    );
