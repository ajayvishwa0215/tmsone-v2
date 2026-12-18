CREATE TABLE digital_documents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    title varchar(180) NOT NULL,
    kind varchar(24) NOT NULL CHECK (kind IN ('CONTRACT','PERMIT','INSURANCE','TRIP_SHEET','INSTRUCTIONS','DELIVERY_PROOF','BILLING','OTHER')),
    link_type varchar(12) NOT NULL CHECK (link_type IN ('GENERAL','TRIP','ORDER','CUSTOMER','CARRIER','VEHICLE','DRIVER','INVOICE')),
    link_id uuid,
    audience varchar(10) NOT NULL CHECK (audience IN ('INTERNAL','CUSTOMER','CARRIER','DRIVER')),
    carrier_recipient_id uuid,
    expires_on date,
    notes varchar(2000),
    status varchar(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','ARCHIVED')),
    current_revision integer NOT NULL DEFAULT 1 CHECK (current_revision > 0),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    FOREIGN KEY (tenant_id,branch_id,carrier_recipient_id) REFERENCES digital_carriers(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,id),
    CHECK ((link_type='GENERAL')=(link_id IS NULL)),
    CHECK (
      audience='INTERNAL'
      OR (audience='CUSTOMER' AND link_type IN ('ORDER','CUSTOMER'))
      OR (audience='DRIVER' AND link_type IN ('TRIP','DRIVER'))
      OR (audience='CARRIER' AND link_type IN ('TRIP','CARRIER'))
    ),
    CHECK ((audience='CARRIER' AND link_type='TRIP')=(carrier_recipient_id IS NOT NULL))
);
CREATE INDEX digital_documents_register_idx ON digital_documents(tenant_id,branch_id,status,updated_at DESC);
CREATE INDEX digital_documents_link_idx ON digital_documents(tenant_id,branch_id,link_type,link_id);

CREATE TABLE digital_document_revisions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    document_id uuid NOT NULL,
    revision integer NOT NULL CHECK (revision > 0),
    filename varchar(160) NOT NULL,
    content_type varchar(32) NOT NULL CHECK (content_type IN ('application/pdf','image/png','image/jpeg')),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 8388608),
    checksum bytea NOT NULL CHECK (octet_length(checksum)=32),
    change_note varchar(1000),
    uploaded_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,document_id) REFERENCES digital_documents(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,document_id,revision)
);
ALTER TABLE digital_documents ADD CONSTRAINT digital_document_current_revision
    FOREIGN KEY (tenant_id,branch_id,id,current_revision)
    REFERENCES digital_document_revisions(tenant_id,branch_id,document_id,revision)
    DEFERRABLE INITIALLY DEFERRED;
