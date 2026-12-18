CREATE TABLE fleet_vehicle_photos (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    slot smallint NOT NULL CHECK (slot BETWEEN 1 AND 8),
    filename varchar(255) NOT NULL CHECK (btrim(filename) <> ''),
    content_type varchar(32) NOT NULL CHECK (content_type IN ('image/png', 'image/jpeg', 'image/webp')),
    width integer NOT NULL CHECK (width > 0),
    height integer NOT NULL CHECK (height > 0),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 5242880),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id) ON DELETE CASCADE,
    UNIQUE (tenant_id,branch_id,vehicle_id,slot)
);

SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE UPDATE, TRUNCATE ON fleet_vehicle_photos FROM tmsone_app;
        GRANT SELECT, INSERT, DELETE ON fleet_vehicle_photos TO tmsone_app;
    END IF;
END;
$$;

-- Record the attachment metadata on the vehicle's history without copying image content.
CREATE TRIGGER tmsone_record_history AFTER INSERT OR DELETE ON public.fleet_vehicle_photos
    FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('VEHICLE',
        'SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch,
            ($1).vehicle_id AS _record, ($1).id AS id, ($1).filename AS filename,
            ($1).content_type AS content_type, ($1).width AS width, ($1).height AS height) r', 'photo');
