ALTER TABLE transport_order_handoffs DROP CONSTRAINT transport_order_handoffs_kind_check;
ALTER TABLE transport_order_handoffs ADD CONSTRAINT transport_order_handoffs_kind_check
    CHECK (kind IN ('REDELIVERY','SECONDARY','LAST_MILE','BORDER'));

CREATE TABLE transport_border_checkpoint_actions (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    stop_id uuid NOT NULL,
    sequence smallint NOT NULL CHECK (sequence > 0),
    request_key uuid NOT NULL,
    request_fingerprint varchar(64) NOT NULL,
    action varchar(12) NOT NULL CHECK (action IN ('REGISTER','HOLD','RELEASE','CONTINUE','HANDOFF')),
    occurred_at timestamp NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    recorded_by uuid NOT NULL REFERENCES app_users(id),
    vehicle_id uuid,
    vehicle_code varchar(40),
    previous_trip_status varchar(16),
    origin_country varchar(2),
    destination_country varchar(2),
    broker_name varchar(180),
    declaration_reference varchar(120),
    reason varchar(2000),
    release_reference varchar(120),
    release_authority varchar(180),
    carrier_name varchar(180),
    vehicle_registration varchar(40),
    handoff_reference varchar(120),
    seal_reference varchar(120),
    planned_dispatch_at timestamp,
    eta timestamp,
    target_trip_id uuid,
    PRIMARY KEY (tenant_id,branch_id,trip_id,stop_id,sequence),
    UNIQUE (tenant_id,branch_id,trip_id,stop_id,request_key),
    FOREIGN KEY (tenant_id,branch_id,trip_id,stop_id) REFERENCES transport_stops (tenant_id,branch_id,trip_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,target_trip_id) REFERENCES transport_trips (tenant_id,branch_id,id),
    CHECK (action <> 'REGISTER' OR (origin_country IS NOT NULL AND destination_country IS NOT NULL AND origin_country <> destination_country)),
    CHECK (action <> 'HOLD' OR (reason IS NOT NULL AND previous_trip_status IS NOT NULL)),
    CHECK (action <> 'RELEASE' OR (release_reference IS NOT NULL AND release_authority IS NOT NULL)),
    CHECK (action <> 'CONTINUE' OR vehicle_id IS NOT NULL),
    CHECK (action <> 'HANDOFF' OR (carrier_name IS NOT NULL AND vehicle_registration IS NOT NULL AND handoff_reference IS NOT NULL
        AND reason IS NOT NULL AND planned_dispatch_at IS NOT NULL AND target_trip_id IS NOT NULL))
);

ALTER TABLE transport_border_checkpoint_actions ENABLE ROW LEVEL SECURITY;

CREATE POLICY tmsone_branch_scope ON transport_border_checkpoint_actions FOR SELECT
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid);

CREATE POLICY transport_border_checkpoint_actor ON transport_border_checkpoint_actions FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
        AND recorded_by = nullif(current_setting('tmsone.actor_id', true), '')::uuid);
