CREATE INDEX audit_events_allocation_history_idx
    ON audit_events(tenant_id,(detail->>'branchId'),occurred_at DESC,id DESC)
    WHERE entity_type='commercial_cost_rule' AND event_key='commercial.allocation.changed';

CREATE TRIGGER record_dispatch_policy_history
AFTER INSERT OR UPDATE OR DELETE ON transport_dispatch_policies
FOR EACH ROW EXECUTE FUNCTION tmsone_record_change('DISPATCH_POLICY',$projection$
    SELECT to_jsonb(projected) FROM (
        SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).id AS _record,
               ($1).version AS version, ($1).effective_on AS effective_on, ($1).change_reason AS change_reason,
               CASE WHEN ($1).published_at IS NULL THEN 'DRAFT' ELSE 'PUBLISHED' END AS status,
               ($1).published_at AS published_at,
               ($1).rules->'customsMode' AS customs_mode, ($1).rules->'customsScope' AS customs_scope,
               ($1).rules->'weightMode' AS weight_mode, ($1).rules->'maxWeightTonnes' AS max_weight_tonnes,
               ($1).rules->'weightReadingRequired' AS weight_reading_required,
               ($1).rules->'weightException' AS weight_exception, ($1).rules->'reeferMode' AS reefer_mode,
               ($1).rules->'minTempC' AS min_temp_c, ($1).rules->'maxTempC' AS max_temp_c,
               ($1).rules->'reeferException' AS reefer_exception,
               ($1).rules->'evidenceMaxAgeMinutes' AS evidence_max_age_minutes,
               ($1).rules->'readinessMode' AS readiness_mode, ($1).rules->'minimumValidityDays' AS minimum_validity_days
    ) AS projected
$projection$,'');

CREATE FUNCTION tmsone_operating_profile_history() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
DECLARE
    prior jsonb;
    updated jsonb;
BEGIN
    -- The virtual profile shown before the first save has these same defaults.
    prior=CASE WHEN TG_OP='INSERT' THEN jsonb_build_object('taxRegistration',NULL,'fiscalStartMonth',1,'leaseCostBasis','MONTHLY')
       ELSE jsonb_build_object('taxRegistration',OLD.tax_registration,'fiscalStartMonth',OLD.fiscal_start_month,
           'leaseCostBasis',OLD.lease_cost_basis) END;
    updated=jsonb_build_object('taxRegistration',NEW.tax_registration,'fiscalStartMonth',NEW.fiscal_start_month,
        'leaseCostBasis',NEW.lease_cost_basis);
    PERFORM public.tmsone_store_iam_history(NEW.tenant_id,'TENANT',NEW.tenant_id,'settings.tenant_profile.updated',
        nullif(current_setting('tmsone.actor_id',true),'')::uuid,prior,updated);
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION tmsone_operating_profile_history() FROM PUBLIC;

CREATE TRIGGER record_operating_profile_history
AFTER INSERT OR UPDATE OF tax_registration,fiscal_start_month,lease_cost_basis ON tenant_operating_profiles
FOR EACH ROW EXECUTE FUNCTION tmsone_operating_profile_history();
