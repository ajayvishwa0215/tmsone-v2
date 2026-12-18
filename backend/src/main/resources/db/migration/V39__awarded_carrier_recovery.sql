ALTER TABLE digital_carrier_awards ADD CONSTRAINT digital_carrier_award_scoped_trip_unique
    UNIQUE (tenant_id,branch_id,id,trip_id);

CREATE TABLE transport_carrier_recoveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    award_id uuid NOT NULL,
    request_key uuid NOT NULL,
    old_vehicle_id uuid NOT NULL,
    old_driver_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    handoff_location varchar(240) NOT NULL,
    release_reference varchar(120) NOT NULL,
    reason varchar(2000) NOT NULL,
    carrier_payable numeric(16,2) NOT NULL CHECK (carrier_payable >= 0),
    currency char(3) NOT NULL,
    financial_note varchar(2000) NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED','WITHDRAWN')),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    decided_by uuid REFERENCES app_users(id),
    decided_at timestamptz,
    decision_note varchar(2000),
    CHECK ((status='PENDING' AND decided_by IS NULL AND decided_at IS NULL AND decision_note IS NULL)
        OR (status<>'PENDING' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND decision_note IS NOT NULL)),
    CHECK (status<>'APPROVED' OR created_by<>decided_by),
    CHECK (old_vehicle_id<>vehicle_id OR old_driver_id<>driver_id),
    UNIQUE (tenant_id,branch_id,trip_id,request_key),
    FOREIGN KEY (tenant_id,branch_id,award_id,trip_id)
        REFERENCES digital_carrier_awards (tenant_id,branch_id,id,trip_id),
    FOREIGN KEY (tenant_id,branch_id,old_vehicle_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,old_driver_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,driver_id) REFERENCES transport_resources (tenant_id,branch_id,id)
);

CREATE UNIQUE INDEX transport_pending_carrier_recovery
    ON transport_carrier_recoveries (tenant_id,branch_id,trip_id) WHERE status='PENDING';
CREATE UNIQUE INDEX transport_approved_carrier_recovery
    ON transport_carrier_recoveries (tenant_id,branch_id,award_id) WHERE status='APPROVED';

SELECT tmsone_apply_branch_policies();
