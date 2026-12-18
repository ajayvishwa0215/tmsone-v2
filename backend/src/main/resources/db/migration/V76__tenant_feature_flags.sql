CREATE TABLE tenant_feature_flags (
    tenant_id uuid NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    feature_key varchar(48) NOT NULL CHECK (feature_key IN (
        'ai.assistant', 'ai.agents', 'documents.intake', 'transport.scheduling'
    )),
    enabled boolean NOT NULL DEFAULT true,
    revision integer NOT NULL DEFAULT 0 CHECK (revision >= 0),
    PRIMARY KEY (tenant_id, feature_key)
);

ALTER TABLE tenant_feature_flags ENABLE ROW LEVEL SECURITY;
CREATE POLICY tmsone_tenant_scope ON tenant_feature_flags
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid);

CREATE FUNCTION tmsone_feature_flag_history() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
BEGIN
    PERFORM public.tmsone_store_iam_history(
        NEW.tenant_id,'TENANT',NEW.tenant_id,'settings.feature_flag.updated',
        nullif(current_setting('tmsone.actor_id',true),'')::uuid,
        jsonb_build_object(NEW.feature_key,OLD.enabled),
        jsonb_build_object(NEW.feature_key,NEW.enabled));
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION tmsone_feature_flag_history() FROM PUBLIC;

CREATE TRIGGER record_feature_flag_history
AFTER UPDATE OF enabled ON tenant_feature_flags
FOR EACH ROW WHEN (OLD.enabled IS DISTINCT FROM NEW.enabled)
EXECUTE FUNCTION tmsone_feature_flag_history();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE DELETE, TRUNCATE ON tenant_feature_flags FROM tmsone_app;
    END IF;
END
$$;
