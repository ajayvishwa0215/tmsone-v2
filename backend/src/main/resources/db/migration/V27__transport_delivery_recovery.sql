ALTER TABLE transport_orders ADD COLUMN original_trip_id uuid;
ALTER TABLE transport_orders ADD CONSTRAINT transport_order_original_trip_fk
    FOREIGN KEY (tenant_id,branch_id,original_trip_id)
    REFERENCES transport_trips (tenant_id,branch_id,id);

ALTER TABLE transport_pods ADD COLUMN request_key uuid;
ALTER TABLE transport_pods ADD COLUMN request_fingerprint varchar(64);

CREATE TABLE transport_partial_deliveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    order_id uuid NOT NULL,
    receiver varchar(180) NOT NULL,
    delivered_at timestamp NOT NULL,
    signature varchar(24) NOT NULL CHECK (signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION','UNAVAILABLE')),
    notes varchar(4000) NOT NULL,
    delivered_quantity numeric(14,3) NOT NULL CHECK (delivered_quantity > 0),
    reference varchar(120),
    file_name varchar(160),
    content_type varchar(32),
    file_bytes bytea CHECK (octet_length(file_bytes) <= 8388608),
    request_key uuid NOT NULL,
    request_fingerprint varchar(64) NOT NULL,
    recorded_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id,branch_id,trip_id,order_id,request_key),
    FOREIGN KEY (tenant_id,branch_id,trip_id,order_id)
        REFERENCES transport_trip_orders (tenant_id,branch_id,trip_id,order_id)
);

CREATE INDEX transport_partial_delivery_order_idx
    ON transport_partial_deliveries (tenant_id,branch_id,order_id,delivered_at);

CREATE TABLE transport_order_handoffs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    order_id uuid NOT NULL,
    source_trip_id uuid NOT NULL,
    target_trip_id uuid NOT NULL,
    request_key uuid NOT NULL,
    sequence integer NOT NULL CHECK (sequence > 0),
    kind varchar(16) NOT NULL CHECK (kind IN ('REDELIVERY','SECONDARY','LAST_MILE')),
    quantity numeric(14,3) NOT NULL CHECK (quantity > 0),
    pickup_location varchar(240) NOT NULL,
    delivery_location varchar(240) NOT NULL,
    reason varchar(2000) NOT NULL,
    planned_dispatch_at timestamp NOT NULL,
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (source_trip_id <> target_trip_id),
    UNIQUE (tenant_id,branch_id,order_id,sequence),
    UNIQUE (tenant_id,branch_id,order_id,request_key),
    UNIQUE (tenant_id,branch_id,source_trip_id,order_id),
    UNIQUE (tenant_id,branch_id,target_trip_id,order_id),
    FOREIGN KEY (tenant_id,branch_id,source_trip_id,order_id)
        REFERENCES transport_trip_orders (tenant_id,branch_id,trip_id,order_id),
    FOREIGN KEY (tenant_id,branch_id,target_trip_id,order_id)
        REFERENCES transport_trip_orders (tenant_id,branch_id,trip_id,order_id)
);
