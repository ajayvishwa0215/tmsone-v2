CREATE TABLE integration_map_settings (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    routing_enabled boolean NOT NULL DEFAULT false,
    geocoding_enabled boolean NOT NULL DEFAULT false,
    updated_by uuid NOT NULL REFERENCES app_users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)
);

CREATE TABLE transport_road_previews (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES app_users(id),
    fingerprint varchar(64) NOT NULL,
    calculation jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now() + interval '20 minutes',
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id)
);
CREATE INDEX transport_road_previews_expiry_idx ON transport_road_previews(tenant_id,branch_id,expires_at);

CREATE TABLE transport_route_geometries (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    waypoints jsonb NOT NULL,
    line jsonb NOT NULL,
    truck jsonb NOT NULL,
    calculated_at timestamptz NOT NULL,
    PRIMARY KEY(tenant_id,branch_id,trip_id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id)
);
SELECT tmsone_apply_branch_policies();
