ALTER TABLE tenant_operating_profiles ADD COLUMN registered_address varchar(500);

CREATE OR REPLACE FUNCTION tmsone_operating_profile_history() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
DECLARE
    prior jsonb;
    updated jsonb;
BEGIN
    -- The virtual profile shown before the first save has these same defaults.
    prior=CASE WHEN TG_OP='INSERT' THEN jsonb_build_object('taxRegistration',NULL,'registeredAddress',NULL,
           'fiscalStartMonth',1,'leaseCostBasis','MONTHLY')
       ELSE jsonb_build_object('taxRegistration',OLD.tax_registration,'registeredAddress',OLD.registered_address,
           'fiscalStartMonth',OLD.fiscal_start_month,'leaseCostBasis',OLD.lease_cost_basis) END;
    updated=jsonb_build_object('taxRegistration',NEW.tax_registration,'registeredAddress',NEW.registered_address,
        'fiscalStartMonth',NEW.fiscal_start_month,'leaseCostBasis',NEW.lease_cost_basis);
    PERFORM public.tmsone_store_iam_history(NEW.tenant_id,'TENANT',NEW.tenant_id,'settings.tenant_profile.updated',
        nullif(current_setting('tmsone.actor_id',true),'')::uuid,prior,updated);
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION tmsone_operating_profile_history() FROM PUBLIC;

CREATE OR REPLACE TRIGGER record_operating_profile_history
AFTER INSERT OR UPDATE OF tax_registration,registered_address,fiscal_start_month,lease_cost_basis ON tenant_operating_profiles
FOR EACH ROW EXECUTE FUNCTION tmsone_operating_profile_history();
