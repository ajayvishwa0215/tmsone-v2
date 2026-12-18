CREATE SEQUENCE digital_tender_number START 7301;

CREATE TABLE digital_carriers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    contact_name varchar(180) NOT NULL,
    email varchar(254) NOT NULL,
    phone varchar(50),
    service_regions varchar(280) NOT NULL,
    services varchar(500),
    trade_licence varchar(120),
    licence_expires_on date,
    insurance_reference varchar(120),
    insurance_expires_on date,
    document_reference varchar(160),
    notes varchar(2000),
    status varchar(14) NOT NULL DEFAULT 'ONBOARDING' CHECK (status IN ('ONBOARDING','ACTIVE','SUSPENDED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,code)
);
CREATE UNIQUE INDEX digital_carriers_branch_name_idx ON digital_carriers(tenant_id,branch_id,lower(name));

CREATE TABLE digital_carrier_capacity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    carrier_id uuid NOT NULL,
    origin varchar(240) NOT NULL,
    destination varchar(240) NOT NULL,
    equipment varchar(25) NOT NULL,
    available_from timestamp NOT NULL,
    available_until timestamp NOT NULL CHECK (available_until > available_from),
    units integer NOT NULL CHECK (units > 0),
    payload_tonnes numeric(12,3) NOT NULL CHECK (payload_tonnes > 0),
    vehicle_reference varchar(120),
    notes varchar(2000),
    status varchar(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,carrier_id) REFERENCES digital_carriers(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,carrier_id,id)
);
CREATE INDEX digital_carrier_capacity_lookup_idx
    ON digital_carrier_capacity(tenant_id,branch_id,carrier_id,available_from) WHERE status='OPEN';

CREATE TABLE digital_carrier_tenders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    reference varchar(40) NOT NULL DEFAULT ('TND-' || nextval('digital_tender_number')),
    origin varchar(240) NOT NULL,
    destination varchar(240) NOT NULL,
    cargo_summary varchar(500),
    weight_tonnes numeric(12,3),
    equipment varchar(25) NOT NULL,
    pickup_at timestamp NOT NULL,
    response_due_at timestamp NOT NULL CHECK (response_due_at < pickup_at),
    budget numeric(16,2) NOT NULL CHECK (budget >= 0),
    currency char(3) NOT NULL,
    requirements varchar(2000),
    status varchar(12) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','OPEN','AWARDED','CANCELLED','CLOSED')),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,id,trip_id),
    UNIQUE (tenant_id,branch_id,reference)
);
CREATE UNIQUE INDEX digital_carrier_one_tender_per_trip_idx
    ON digital_carrier_tenders(tenant_id,branch_id,trip_id) WHERE status IN ('DRAFT','OPEN','AWARDED');

CREATE TABLE digital_tender_invitations (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tender_id uuid NOT NULL,
    carrier_id uuid NOT NULL,
    invited_by uuid NOT NULL REFERENCES app_users(id),
    invited_at timestamptz NOT NULL DEFAULT now(),
    note varchar(1500),
    PRIMARY KEY (tenant_id,branch_id,tender_id,carrier_id),
    FOREIGN KEY (tenant_id,branch_id,tender_id) REFERENCES digital_carrier_tenders(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,carrier_id) REFERENCES digital_carriers(tenant_id,branch_id,id)
);
CREATE INDEX digital_tender_invited_carrier_idx ON digital_tender_invitations(tenant_id,branch_id,carrier_id,tender_id);

CREATE TABLE digital_tender_responses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tender_id uuid NOT NULL,
    carrier_id uuid NOT NULL,
    revision integer NOT NULL CHECK (revision >= 1),
    decision varchar(12) NOT NULL CHECK (decision IN ('ACCEPT','DECLINE','CLARIFY')),
    quoted_rate numeric(16,2) CHECK (quoted_rate >= 0),
    capacity_id uuid,
    vehicle_reference varchar(120),
    availability varchar(24) CHECK (availability IN ('CONFIRMED','REVISED_WINDOW','SUBJECT_TO_CONFIRMATION')),
    revised_pickup_at timestamp,
    notes varchar(2000),
    submitted_by uuid NOT NULL REFERENCES app_users(id),
    submitted_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,tender_id,carrier_id)
        REFERENCES digital_tender_invitations(tenant_id,branch_id,tender_id,carrier_id),
    FOREIGN KEY (tenant_id,branch_id,carrier_id,capacity_id)
        REFERENCES digital_carrier_capacity(tenant_id,branch_id,carrier_id,id),
    UNIQUE (tenant_id,branch_id,tender_id,carrier_id,id),
    UNIQUE (tenant_id,branch_id,tender_id,carrier_id,revision),
    CHECK (decision <> 'ACCEPT' OR (quoted_rate IS NOT NULL AND availability IS NOT NULL)),
    CHECK ((availability IS DISTINCT FROM 'REVISED_WINDOW') OR revised_pickup_at IS NOT NULL)
);

CREATE TABLE digital_carrier_awards (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tender_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    carrier_id uuid NOT NULL,
    response_id uuid NOT NULL,
    amount numeric(16,2) NOT NULL CHECK (amount >= 0),
    currency char(3) NOT NULL,
    pickup_at timestamp NOT NULL,
    vehicle_reference varchar(120),
    notes varchar(2000),
    status varchar(10) NOT NULL DEFAULT 'AWARDED' CHECK (status IN ('AWARDED','REVOKED')),
    awarded_by uuid NOT NULL REFERENCES app_users(id),
    awarded_at timestamptz NOT NULL DEFAULT now(),
    revoked_by uuid REFERENCES app_users(id),
    revoked_at timestamptz,
    revocation_reason varchar(2000),
    FOREIGN KEY (tenant_id,branch_id,tender_id,trip_id) REFERENCES digital_carrier_tenders(tenant_id,branch_id,id,trip_id),
    FOREIGN KEY (tenant_id,branch_id,tender_id,carrier_id,response_id)
        REFERENCES digital_tender_responses(tenant_id,branch_id,tender_id,carrier_id,id),
    UNIQUE (tenant_id,branch_id,id)
);
CREATE UNIQUE INDEX digital_carrier_active_award_idx
    ON digital_carrier_awards(tenant_id,branch_id,trip_id) WHERE status='AWARDED';
CREATE INDEX digital_carrier_award_lookup_idx ON digital_carrier_awards(tenant_id,branch_id,carrier_id,pickup_at);

CREATE TABLE digital_tender_activity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    tender_id uuid NOT NULL,
    carrier_id uuid,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    action varchar(30) NOT NULL,
    note varchar(2000),
    occurred_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,tender_id) REFERENCES digital_carrier_tenders(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,carrier_id) REFERENCES digital_carriers(tenant_id,branch_id,id)
);
CREATE INDEX digital_tender_activity_lookup_idx ON digital_tender_activity(tenant_id,branch_id,tender_id,occurred_at DESC);

ALTER TABLE commercial_settlements ADD COLUMN carrier_id uuid;
ALTER TABLE commercial_settlements
    ADD CONSTRAINT commercial_settlement_carrier_fk FOREIGN KEY (tenant_id,branch_id,carrier_id)
    REFERENCES digital_carriers(tenant_id,branch_id,id),
    ADD CONSTRAINT commercial_settlement_carrier_kind CHECK (carrier_id IS NULL OR payee_type='CARRIER');
CREATE UNIQUE INDEX commercial_active_network_carrier_settlement_idx
    ON commercial_settlements(tenant_id,branch_id,trip_id,carrier_id)
    WHERE carrier_id IS NOT NULL AND status<>'VOID';
CREATE INDEX commercial_carrier_portal_settlement_idx
    ON commercial_settlements(tenant_id,branch_id,carrier_id,service_on DESC)
    WHERE carrier_id IS NOT NULL AND status IN ('APPROVED','SETTLED');

INSERT INTO digital_carriers(tenant_id,branch_id,code,name,contact_name,email,phone,service_regions,services,
    trade_licence,licence_expires_on,insurance_reference,insurance_expires_on,document_reference,status)
SELECT b.tenant_id,b.id,'FALCON','Falcon Carrier Network','Carrier Operations','dispatch@falcon.example',
    '+971 4 555 0101','Dubai, Abu Dhabi, Sharjah','Flatbed, full truckload',
    'DEMO-LIC-FALCON',current_date + 365,'DEMO-INS-FALCON',current_date + 365,'DEMO-FALCON-ONBOARDING','ACTIVE'
FROM branches b JOIN tenants t ON t.id=b.tenant_id WHERE t.code='GULF-TRANS' AND b.code='DXB';

INSERT INTO digital_carrier_capacity(tenant_id,branch_id,carrier_id,origin,destination,equipment,
    available_from,available_until,units,payload_tonnes,vehicle_reference)
SELECT tenant_id,branch_id,id,'Jebel Ali','Al Ain','FLATBED',current_date::timestamp,(current_date + 30)::timestamp,
    1,24,'DEMO-FLT-24'
FROM digital_carriers WHERE code='FALCON';
