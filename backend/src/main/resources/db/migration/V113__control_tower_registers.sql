CREATE INDEX transport_trip_recent_dashboard_idx
    ON transport_trips (tenant_id, branch_id, updated_at DESC, id DESC)
    WHERE status <> 'CANCELLED';

CREATE INDEX transport_trip_moving_dashboard_idx
    ON transport_trips (tenant_id, branch_id, reference, id)
    WHERE status IN ('DISPATCHED','IN_TRANSIT','DELAYED');

CREATE INDEX transport_order_pickup_dashboard_idx
    ON transport_orders (tenant_id, branch_id, pickup_at, reference, id)
    WHERE status NOT IN ('CANCELLED','DRAFT');

CREATE INDEX transport_order_delivery_dashboard_idx
    ON transport_orders (tenant_id, branch_id, delivery_at, reference, id)
    WHERE status IN ('DELIVERED','CLOSED');

CREATE INDEX transport_event_delivery_dashboard_idx
    ON transport_events (tenant_id, branch_id, occurred_at, trip_id)
    WHERE event_type = 'DELIVERED';

CREATE INDEX transport_pod_delivery_dashboard_idx
    ON transport_pods (tenant_id, branch_id, delivered_at, trip_id);

CREATE INDEX commercial_invoice_issue_dashboard_idx
    ON commercial_invoices (tenant_id, branch_id, currency, issued_at DESC, reference, id)
    WHERE status = 'ISSUED';
