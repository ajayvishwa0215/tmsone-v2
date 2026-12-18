CREATE INDEX transport_order_register_idx ON transport_orders (tenant_id, branch_id, created_at DESC, reference DESC);
CREATE INDEX transport_load_register_idx ON transport_loads (tenant_id, branch_id, created_at DESC, reference DESC);
CREATE INDEX transport_trip_register_idx ON transport_trips (tenant_id, branch_id, created_at DESC, reference DESC);

CREATE INDEX transport_order_status_register_idx ON transport_orders (tenant_id, branch_id, status, created_at DESC, reference DESC);
CREATE INDEX transport_load_status_register_idx ON transport_loads (tenant_id, branch_id, status, created_at DESC, reference DESC);
CREATE INDEX transport_trip_status_register_idx ON transport_trips (tenant_id, branch_id, status, created_at DESC, reference DESC);

CREATE INDEX transport_order_unplanned_register_idx ON transport_orders (tenant_id, branch_id, created_at DESC, reference DESC)
    WHERE status = 'BOOKED' AND load_id IS NULL AND trip_id IS NULL;
