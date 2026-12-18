-- The migration owner installs policies. Runtime users must not own these tables
-- or hold BYPASSRLS. A missing application scope matches no operational rows.
CREATE FUNCTION tmsone_apply_branch_policies() RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog
AS $$
DECLARE
    target record;
BEGIN
    FOR target IN
        SELECT c.relname AS name
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')
          AND c.relname ~ '^(transport|fleet|commercial|digital|analytics|integration|branch_operating)_'
          AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='tenant_id' AND NOT a.attisdropped)
          AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='branch_id' AND NOT a.attisdropped)
    LOOP
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', target.name);
        IF NOT EXISTS (
            SELECT 1 FROM pg_policies p
            WHERE p.schemaname='public' AND p.tablename=target.name AND p.policyname='tmsone_branch_scope'
        ) THEN
            EXECUTE format($policy$
                CREATE POLICY tmsone_branch_scope ON public.%I
                USING (
                    tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
                    AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
                )
                WITH CHECK (
                    tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
                    AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
                )
                $policy$, target.name);
        END IF;
    END LOOP;

    FOR target IN
        SELECT c.relname AS name
        FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
        WHERE n.nspname='public' AND c.relkind='v'
          AND c.relname ~ '^(transport|fleet|commercial|digital|analytics|integration)_'
    LOOP
        EXECUTE format('ALTER VIEW public.%I SET (security_invoker = true)', target.name);
    END LOOP;
END;
$$;
REVOKE ALL ON FUNCTION tmsone_apply_branch_policies() FROM PUBLIC;
SELECT tmsone_apply_branch_policies();

ALTER TABLE tenant_operating_profiles ENABLE ROW LEVEL SECURITY;
CREATE POLICY tmsone_tenant_scope ON tenant_operating_profiles
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid);

-- IAM has to resolve the partner's assigned branch before opening that branch.
CREATE FUNCTION tmsone_partner_membership(target_tenant uuid, target_membership uuid)
RETURNS TABLE(branch_id uuid, status varchar)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog
AS $$
    SELECT p.branch_id,p.status FROM public.digital_partner_accounts p
    WHERE p.tenant_id=target_tenant AND p.membership_id=target_membership
$$;
REVOKE ALL ON FUNCTION tmsone_partner_membership(uuid,uuid) FROM PUBLIC;

-- Currency is a tenant-wide invariant. Return only whether this tenant has activity.
CREATE FUNCTION tmsone_has_operational_activity(target_tenant uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog
AS $$
    SELECT CASE
        WHEN target_tenant IS DISTINCT FROM nullif(current_setting('tmsone.tenant_id', true), '')::uuid THEN true
        ELSE (
            EXISTS(SELECT 1 FROM public.transport_orders WHERE tenant_id=target_tenant)
            OR EXISTS(SELECT 1 FROM public.transport_trips WHERE tenant_id=target_tenant)
            OR EXISTS(SELECT 1 FROM public.transport_resources WHERE tenant_id=target_tenant)
            OR EXISTS(SELECT 1 FROM public.commercial_rate_versions WHERE tenant_id=target_tenant)
            OR EXISTS(SELECT 1 FROM public.digital_carrier_tenders WHERE tenant_id=target_tenant)
        )
    END
$$;
REVOKE ALL ON FUNCTION tmsone_has_operational_activity(uuid) FROM PUBLIC;

-- The platform diagnostics page may read aggregate queue counters across branches.
-- No document, customer, provider or job payload is visible through this function.
CREATE FUNCTION tmsone_platform_queue_counts(actor uuid, auth_revision_value bigint)
RETURNS TABLE (
    outbox_pending bigint, outbox_published bigint, outbox_failed bigint,
    delivery_pending bigint, delivery_failed bigint, delivery_succeeded bigint,
    preview_succeeded bigint, preview_failed bigint, last_preview_at timestamptz
)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog
AS $$
    SELECT o.pending,o.published,o.failed,d.pending,d.failed,d.succeeded,d.preview_succeeded,d.preview_failed,d.last_preview_at
    FROM (
        SELECT count(*) FILTER (WHERE status='PENDING') AS pending,
               count(*) FILTER (WHERE status='PUBLISHED') AS published,
               count(*) FILTER (WHERE status='FAILED') AS failed
        FROM public.digital_outbox
    ) o CROSS JOIN (
        SELECT count(*) FILTER (WHERE execution_mode='PROVIDER' AND status IN ('PENDING','PROCESSING','RETRY')) AS pending,
               count(*) FILTER (WHERE execution_mode='PROVIDER' AND status IN ('FAILED','DEAD_LETTER')) AS failed,
               count(*) FILTER (WHERE execution_mode='PROVIDER' AND status='SUCCEEDED') AS succeeded,
               count(*) FILTER (WHERE execution_mode='LOCAL_PREVIEW' AND status='SUCCEEDED') AS preview_succeeded,
               count(*) FILTER (WHERE execution_mode='LOCAL_PREVIEW' AND status='FAILED') AS preview_failed,
               max(completed_at) FILTER (WHERE execution_mode='LOCAL_PREVIEW') AS last_preview_at
        FROM public.integration_deliveries
    ) d
    WHERE EXISTS (
        SELECT 1 FROM public.app_users u
        WHERE u.id=actor AND u.is_platform_admin AND u.status='ACTIVE' AND u.auth_revision=auth_revision_value
    )
$$;
REVOKE ALL ON FUNCTION tmsone_platform_queue_counts(uuid,bigint) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        GRANT EXECUTE ON FUNCTION tmsone_partner_membership(uuid,uuid) TO tmsone_app;
        GRANT EXECUTE ON FUNCTION tmsone_has_operational_activity(uuid) TO tmsone_app;
        GRANT EXECUTE ON FUNCTION tmsone_platform_queue_counts(uuid,bigint) TO tmsone_app;
        REVOKE UPDATE, DELETE, TRUNCATE ON audit_events FROM tmsone_app;
    END IF;
END;
$$;
