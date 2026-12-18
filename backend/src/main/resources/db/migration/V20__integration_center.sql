ALTER TABLE integration_connectors ADD COLUMN branch_id uuid;
ALTER TABLE integration_connectors
    ADD CONSTRAINT integration_connector_branch_fk FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    ADD CONSTRAINT integration_connector_scope_uq UNIQUE (tenant_id,branch_id,id);
ALTER TABLE integration_connectors DROP CONSTRAINT integration_connectors_tenant_id_connector_key_key;
CREATE UNIQUE INDEX integration_connector_scoped_key_uq
    ON integration_connectors(tenant_id,branch_id,connector_key) NULLS NOT DISTINCT;

ALTER TABLE digital_outbox ADD CONSTRAINT digital_outbox_branch_scope_uq UNIQUE (tenant_id,branch_id,id);
CREATE INDEX digital_outbox_branch_time_idx ON digital_outbox(tenant_id,branch_id,created_at DESC,id DESC);

ALTER TABLE integration_deliveries ADD COLUMN branch_id uuid;
ALTER TABLE integration_deliveries ADD COLUMN execution_mode varchar(16) NOT NULL DEFAULT 'PROVIDER'
    CHECK (execution_mode IN ('PROVIDER','LOCAL_PREVIEW'));
ALTER TABLE integration_deliveries ADD COLUMN source_event_id uuid;
ALTER TABLE integration_deliveries ADD COLUMN requested_by uuid REFERENCES app_users(id);
ALTER TABLE integration_deliveries
    ADD CONSTRAINT integration_delivery_connector_scope_fk FOREIGN KEY (tenant_id,branch_id,connector_id)
        REFERENCES integration_connectors(tenant_id,branch_id,id),
    ADD CONSTRAINT integration_delivery_event_scope_fk FOREIGN KEY (tenant_id,branch_id,source_event_id)
        REFERENCES digital_outbox(tenant_id,branch_id,id),
    ADD CONSTRAINT integration_local_preview_scope CHECK (execution_mode<>'LOCAL_PREVIEW' OR (branch_id IS NOT NULL AND requested_by IS NOT NULL)),
    ADD CONSTRAINT integration_delivery_scope_uq UNIQUE (tenant_id,branch_id,id);
CREATE INDEX integration_deliveries_branch_time_idx
    ON integration_deliveries(tenant_id,branch_id,created_at DESC,id DESC);

CREATE TABLE integration_delivery_attempts (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    delivery_id uuid NOT NULL,
    attempt_no integer NOT NULL CHECK (attempt_no>0),
    outcome varchar(10) NOT NULL CHECK (outcome IN ('SUCCEEDED','FAILED')),
    summary varchar(260) NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    started_at timestamptz NOT NULL,
    completed_at timestamptz NOT NULL CHECK (completed_at>=started_at),
    PRIMARY KEY (tenant_id,branch_id,delivery_id,attempt_no),
    FOREIGN KEY (tenant_id,branch_id,delivery_id) REFERENCES integration_deliveries(tenant_id,branch_id,id)
);
