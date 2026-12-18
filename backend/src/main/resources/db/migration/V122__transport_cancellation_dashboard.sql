CREATE INDEX transport_event_cancellation_dashboard_idx
    ON transport_events (tenant_id,branch_id,occurred_at,trip_id)
    WHERE event_type='CANCELLED';
