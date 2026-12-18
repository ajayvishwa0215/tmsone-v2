CREATE SEQUENCE digital_customer_request_number START 2401;
CREATE SEQUENCE digital_customer_thread_number START 1001;

CREATE TABLE digital_customer_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    reference varchar(32) NOT NULL DEFAULT ('REQ-' || nextval('digital_customer_request_number')),
    customer_reference varchar(120),
    pickup_location varchar(240) NOT NULL,
    delivery_location varchar(240) NOT NULL,
    pickup_at timestamp NOT NULL,
    delivery_at timestamp CHECK (delivery_at >= pickup_at),
    cargo_description varchar(500) NOT NULL,
    quantity numeric(14,3) NOT NULL CHECK (quantity > 0),
    unit varchar(40) NOT NULL,
    weight_tonnes numeric(12,3) NOT NULL CHECK (weight_tonnes >= 0),
    equipment varchar(25) NOT NULL,
    service_type varchar(25) NOT NULL,
    target_rate numeric(16,2) CHECK (target_rate >= 0),
    approved_rate numeric(16,2) CHECK (approved_rate >= 0),
    pickup_contact varchar(180),
    delivery_contact varchar(180),
    priority varchar(12) NOT NULL CHECK (priority IN ('STANDARD','HIGH','CRITICAL')),
    instructions varchar(4000),
    status varchar(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN (
        'DRAFT','SUBMITTED','UNDER_REVIEW','RETURNED','APPROVED','REJECTED','CONVERTED','WITHDRAWN')),
    version integer NOT NULL DEFAULT 1,
    order_id uuid,
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((status='CONVERTED') = (order_id IS NOT NULL)),
    CHECK (status NOT IN ('APPROVED','CONVERTED') OR approved_rate IS NOT NULL),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, customer_id) REFERENCES transport_customers (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, order_id) REFERENCES transport_orders (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, customer_id, id),
    UNIQUE (tenant_id, branch_id, reference),
    UNIQUE (tenant_id, branch_id, order_id)
);
CREATE INDEX digital_customer_request_register_idx
    ON digital_customer_requests (tenant_id, branch_id, customer_id, status, updated_at DESC);

CREATE TABLE digital_customer_request_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    request_id uuid NOT NULL,
    action varchar(20) NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    actor_side varchar(12) NOT NULL CHECK (actor_side IN ('OPERATIONS','CUSTOMER')),
    note varchar(2000),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (tenant_id, branch_id, request_id) REFERENCES digital_customer_requests (tenant_id, branch_id, id)
);
CREATE INDEX digital_customer_request_event_idx
    ON digital_customer_request_events (tenant_id, branch_id, request_id, occurred_at DESC);

CREATE TABLE digital_customer_threads (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    reference varchar(32) NOT NULL DEFAULT ('MSG-' || nextval('digital_customer_thread_number')),
    request_id uuid,
    order_id uuid,
    subject varchar(180) NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED')),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (request_id IS NULL OR order_id IS NULL),
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id),
    FOREIGN KEY (tenant_id, branch_id, customer_id) REFERENCES transport_customers (tenant_id, branch_id, id),
    FOREIGN KEY (tenant_id, branch_id, customer_id, request_id)
        REFERENCES digital_customer_requests (tenant_id, branch_id, customer_id, id),
    FOREIGN KEY (tenant_id, branch_id, order_id) REFERENCES transport_orders (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, reference)
);
CREATE INDEX digital_customer_thread_register_idx
    ON digital_customer_threads (tenant_id, branch_id, customer_id, status, updated_at DESC);

CREATE TABLE digital_customer_messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    thread_id uuid NOT NULL,
    body varchar(4000) NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    actor_side varchar(12) NOT NULL CHECK (actor_side IN ('OPERATIONS','CUSTOMER')),
    sent_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (tenant_id, branch_id, thread_id) REFERENCES digital_customer_threads (tenant_id, branch_id, id)
);
CREATE INDEX digital_customer_thread_messages_idx
    ON digital_customer_messages (tenant_id, branch_id, thread_id, sent_at, id);

CREATE INDEX transport_order_customer_portal_idx
    ON transport_orders (tenant_id, branch_id, customer_id, pickup_at DESC);
