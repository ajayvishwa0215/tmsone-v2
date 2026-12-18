CREATE TABLE transport_multimodal_shipments (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    order_id uuid NOT NULL,
    inbound_trip_id uuid NOT NULL,
    outbound_trip_id uuid,
    mode varchar(8) NOT NULL CHECK (mode IN ('RAIL','WATER')),
    origin_terminal varchar(240) NOT NULL,
    destination_terminal varchar(240) NOT NULL,
    operator_name varchar(180) NOT NULL,
    booking_reference varchar(120) NOT NULL,
    service_reference varchar(120) NOT NULL,
    equipment_reference varchar(120),
    planned_departure_at timestamp NOT NULL,
    planned_arrival_at timestamp NOT NULL CHECK (planned_arrival_at > planned_departure_at),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,order_id),
    UNIQUE (tenant_id,branch_id,inbound_trip_id),
    UNIQUE (tenant_id,branch_id,outbound_trip_id),
    CHECK (inbound_trip_id <> outbound_trip_id),
    FOREIGN KEY (tenant_id,branch_id,inbound_trip_id,order_id)
        REFERENCES transport_trip_orders (tenant_id,branch_id,trip_id,order_id),
    FOREIGN KEY (tenant_id,branch_id,outbound_trip_id,order_id)
        REFERENCES transport_trip_orders (tenant_id,branch_id,trip_id,order_id)
);

CREATE TABLE transport_multimodal_milestones (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    order_id uuid NOT NULL,
    request_key uuid NOT NULL,
    action varchar(18) NOT NULL CHECK (action IN ('HANDOFF_TO_MAIN','DEPART_MAIN','ARRIVE_MAIN','HANDOFF_TO_ROAD')),
    evidence_reference varchar(120) NOT NULL,
    notes varchar(2000),
    occurred_at timestamp NOT NULL,
    planned_dispatch_at timestamp,
    recorded_by uuid NOT NULL REFERENCES app_users(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((action = 'HANDOFF_TO_ROAD') = (planned_dispatch_at IS NOT NULL)),
    PRIMARY KEY (tenant_id,branch_id,order_id,action),
    UNIQUE (tenant_id,branch_id,order_id,request_key),
    FOREIGN KEY (tenant_id,branch_id,order_id)
        REFERENCES transport_multimodal_shipments (tenant_id,branch_id,order_id)
);

ALTER TABLE transport_multimodal_shipments ENABLE ROW LEVEL SECURITY;
ALTER TABLE transport_multimodal_milestones ENABLE ROW LEVEL SECURITY;

CREATE POLICY multimodal_shipment_branch_read ON transport_multimodal_shipments FOR SELECT
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid);
CREATE POLICY multimodal_shipment_branch_create ON transport_multimodal_shipments FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
        AND created_by = nullif(current_setting('tmsone.actor_id', true), '')::uuid);
CREATE POLICY multimodal_shipment_branch_update ON transport_multimodal_shipments FOR UPDATE
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid);
CREATE POLICY multimodal_milestones_branch_read ON transport_multimodal_milestones FOR SELECT
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid);
CREATE POLICY multimodal_milestones_branch_create ON transport_multimodal_milestones FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
        AND recorded_by = nullif(current_setting('tmsone.actor_id', true), '')::uuid);
