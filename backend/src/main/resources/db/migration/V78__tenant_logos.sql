CREATE TABLE tenant_logos (
    tenant_id uuid PRIMARY KEY REFERENCES tenants(id) ON DELETE CASCADE,
    version uuid NOT NULL DEFAULT gen_random_uuid(),
    filename varchar(180) NOT NULL,
    content_type varchar(24) NOT NULL CHECK (content_type IN ('image/png','image/jpeg','image/webp')),
    pixel_width integer NOT NULL CHECK (pixel_width > 0),
    pixel_height integer NOT NULL CHECK (pixel_height > 0),
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 524288)
);

ALTER TABLE tenant_logos ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_logo_scope ON tenant_logos
    USING (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid);

CREATE FUNCTION tmsone_tenant_logo_history() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
DECLARE
    tenant uuid := coalesce(NEW.tenant_id,OLD.tenant_id);
    actor uuid := nullif(current_setting('tmsone.actor_id',true),'')::uuid;
    prior jsonb := '{}'::jsonb;
    updated jsonb := '{}'::jsonb;
    action text;
BEGIN
    IF actor IS NULL OR tenant IS DISTINCT FROM nullif(current_setting('tmsone.tenant_id',true),'')::uuid THEN
        RETURN NULL;
    END IF;

    IF TG_OP <> 'INSERT' THEN
        prior := jsonb_build_object('organization_logo',OLD.filename,'logo_version',OLD.version,
            'image_width',OLD.pixel_width,'image_height',OLD.pixel_height);
    END IF;
    IF TG_OP <> 'DELETE' THEN
        updated := jsonb_build_object('organization_logo',NEW.filename,'logo_version',NEW.version,
            'image_width',NEW.pixel_width,'image_height',NEW.pixel_height);
    END IF;
    action := CASE TG_OP WHEN 'INSERT' THEN 'settings.organization_logo.uploaded'
        WHEN 'UPDATE' THEN 'settings.organization_logo.replaced' ELSE 'settings.organization_logo.removed' END;
    PERFORM public.tmsone_store_iam_history(tenant,'TENANT',tenant,action,actor,prior,updated);
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION tmsone_tenant_logo_history() FROM PUBLIC;

CREATE TRIGGER record_tenant_logo_history
AFTER INSERT OR UPDATE OR DELETE ON tenant_logos
FOR EACH ROW EXECUTE FUNCTION tmsone_tenant_logo_history();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE ALL ON tenant_logos FROM tmsone_app;
        GRANT SELECT,INSERT,UPDATE,DELETE ON tenant_logos TO tmsone_app;
    END IF;
END
$$;
