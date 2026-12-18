CREATE INDEX transport_tracking_awaiting_assignment_idx ON transport_orders (tenant_id, branch_id)
    WHERE status = 'BOOKED' AND trip_id IS NULL;

CREATE INDEX transport_project_register_idx ON transport_projects (tenant_id, branch_id, booking_date DESC, reference DESC);
CREATE INDEX transport_project_customer_register_idx
    ON transport_projects (tenant_id, branch_id, customer_id, booking_date DESC, reference DESC);
CREATE INDEX transport_project_status_register_idx
    ON transport_projects (tenant_id, branch_id, status, booking_date DESC, reference DESC);

CREATE INDEX transport_project_job_register_idx
    ON transport_project_jobs (tenant_id, branch_id, project_id, start_at DESC, reference DESC);
CREATE INDEX transport_project_job_status_register_idx
    ON transport_project_jobs (tenant_id, branch_id, project_id, status, start_at DESC, reference DESC);
CREATE INDEX transport_project_container_register_idx
    ON transport_project_containers (tenant_id, branch_id, project_id, container_number) WHERE active;
