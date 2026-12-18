ALTER TABLE transport_events
    ADD COLUMN driver_id uuid,
    ADD CONSTRAINT transport_event_driver_fk FOREIGN KEY (tenant_id, branch_id, driver_id)
        REFERENCES transport_resources (tenant_id, branch_id, id),
    ADD CONSTRAINT transport_attendance_requires_driver CHECK (
        event_type NOT IN ('DRIVER_CHECK_IN', 'DRIVER_CHECK_OUT') OR driver_id IS NOT NULL
    );

CREATE INDEX transport_event_driver_attendance_idx
    ON transport_events (tenant_id, branch_id, trip_id, driver_id, created_at)
    WHERE event_type IN ('DRIVER_CHECK_IN', 'DRIVER_CHECK_OUT');

-- Assignments and attendance are ordered after acquiring the shared branch lock.
ALTER TABLE transport_assignment_changes ALTER COLUMN created_at SET DEFAULT clock_timestamp();
