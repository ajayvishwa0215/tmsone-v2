CREATE INDEX fleet_work_order_register_idx ON fleet_work_orders (tenant_id, branch_id, opened_at DESC, code DESC);
CREATE INDEX fleet_work_order_status_register_idx ON fleet_work_orders (tenant_id, branch_id, status, opened_at DESC, code DESC);
CREATE INDEX fleet_breakdown_register_idx ON fleet_work_orders (tenant_id, branch_id, opened_at DESC, code DESC)
    WHERE breakdown_at IS NOT NULL;
CREATE INDEX fleet_service_register_idx ON fleet_service_schedules (tenant_id, branch_id, due_date, created_at DESC, code DESC);
CREATE INDEX fleet_service_status_register_idx ON fleet_service_schedules
    (tenant_id, branch_id, status, due_date, created_at DESC, code DESC);
