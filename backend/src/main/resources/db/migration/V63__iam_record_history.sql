CREATE TABLE iam_record_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    record_kind varchar(32) NOT NULL CHECK (record_kind IN ('USER','ROLE','BRANCH','TENANT','AUTH_POLICY')),
    record_id uuid NOT NULL,
    action varchar(100) NOT NULL,
    actor_user_id uuid,
    actor_name varchar(180),
    browser varchar(16),
    platform varchar(16),
    changes jsonb NOT NULL CHECK (jsonb_typeof(changes)='array'),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX iam_record_history_scope_idx
    ON iam_record_history(tenant_id,record_kind,record_id,occurred_at DESC,id DESC);
ALTER TABLE iam_record_history ENABLE ROW LEVEL SECURITY;
CREATE POLICY iam_record_history_read ON iam_record_history FOR SELECT USING (
    tenant_id = nullif(current_setting('tmsone.iam_history_tenant',true),'')::uuid
);

CREATE FUNCTION tmsone_store_iam_history(
    tenant uuid, kind text, entity uuid, operation text, actor uuid,
    prior jsonb, updated jsonb, activity_id uuid DEFAULT NULL
) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
DECLARE
    patch jsonb;
    actor_display text;
BEGIN
    IF tenant IS DISTINCT FROM coalesce(
        nullif(current_setting('tmsone.iam_history_tenant',true),'')::uuid,
        nullif(current_setting('tmsone.tenant_id',true),'')::uuid
    ) THEN
        RAISE EXCEPTION 'IAM history tenant scope is required' USING ERRCODE='42501';
    END IF;

    SELECT jsonb_agg(jsonb_build_object(
        'field', item.key, 'before', prior->item.key, 'after', updated->item.key
    ) ORDER BY item.key)
    INTO patch
    FROM jsonb_object_keys(prior || updated) AS item(key)
    WHERE nullif(prior->item.key,'null'::jsonb) IS DISTINCT FROM nullif(updated->item.key,'null'::jsonb);

    IF patch IS NULL THEN RETURN; END IF;
    SELECT display_name INTO actor_display FROM public.app_users WHERE id=actor;
    INSERT INTO public.iam_record_history(id,tenant_id,record_kind,record_id,action,actor_user_id,actor_name,
        browser,platform,changes)
    VALUES (coalesce(activity_id,gen_random_uuid()),tenant,kind,entity,operation,actor,actor_display,
        nullif(current_setting('tmsone.audit_browser',true),''),
        nullif(current_setting('tmsone.audit_platform',true),''),patch);
END
$$;

CREATE FUNCTION tmsone_tenant_details_history() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
BEGIN
    -- Operating settings writes tenant details in the active branch's scope.
    IF NEW.id IS DISTINCT FROM nullif(current_setting('tmsone.tenant_id',true),'')::uuid THEN
        RETURN NULL;
    END IF;
    PERFORM public.tmsone_store_iam_history(NEW.id,'TENANT',NEW.id,'settings.tenant_details.updated',
        nullif(current_setting('tmsone.actor_id',true),'')::uuid,
        jsonb_build_object('name',OLD.name,'name_ar',OLD.name_ar,'country_code',OLD.country_code,
            'currency',OLD.currency,'tax_rate',OLD.tax_rate,'timezone',OLD.timezone,'default_locale',OLD.default_locale),
        jsonb_build_object('name',NEW.name,'name_ar',NEW.name_ar,'country_code',NEW.country_code,
            'currency',NEW.currency,'tax_rate',NEW.tax_rate,'timezone',NEW.timezone,'default_locale',NEW.default_locale));
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION tmsone_tenant_details_history() FROM PUBLIC;

CREATE TRIGGER record_tenant_details_history
AFTER UPDATE OF name,name_ar,country_code,currency,tax_rate,timezone,default_locale ON tenants
FOR EACH ROW EXECUTE FUNCTION tmsone_tenant_details_history();
REVOKE ALL ON FUNCTION tmsone_store_iam_history(uuid,text,uuid,text,uuid,jsonb,jsonb,uuid) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE INSERT,UPDATE,DELETE,TRUNCATE ON iam_record_history FROM tmsone_app;
        GRANT SELECT ON iam_record_history TO tmsone_app;
        GRANT EXECUTE ON FUNCTION tmsone_store_iam_history(uuid,text,uuid,text,uuid,jsonb,jsonb,uuid) TO tmsone_app;
    END IF;
END
$$;
