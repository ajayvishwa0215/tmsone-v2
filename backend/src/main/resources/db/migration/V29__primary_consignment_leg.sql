CREATE TABLE transport_consignment_legs (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    order_id uuid NOT NULL,
    pickup_location varchar(240) NOT NULL,
    delivery_location varchar(240) NOT NULL,
    reason varchar(2000) NOT NULL,
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,trip_id),
    UNIQUE (tenant_id,branch_id,order_id),
    FOREIGN KEY (tenant_id,branch_id,trip_id,order_id)
        REFERENCES transport_trip_orders (tenant_id,branch_id,trip_id,order_id)
);
