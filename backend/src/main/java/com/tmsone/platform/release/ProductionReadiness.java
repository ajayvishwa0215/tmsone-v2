package com.tmsone.platform.release;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("production")
final class ProductionReadiness implements ApplicationRunner {
    private final JdbcTemplate database;
    private final String scanner;

    ProductionReadiness(JdbcTemplate database, @Value("${tmsone.uploads.scan-host:}") String scanner) {
        this.database = database;
        this.scanner = scanner;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (scanner.isBlank()) throw new IllegalStateException("A private production upload scanner is required");
        boolean databaseReady = Boolean.TRUE.equals(database.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version='129' AND success)
                AND EXISTS (SELECT 1 FROM app_users WHERE is_platform_admin AND status='ACTIVE')
                AND NOT EXISTS (SELECT 1 FROM tenant_groups WHERE code='TMSONE-DEMO')
                AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname=current_user AND rolname='tmsone_app'
                    AND NOT rolsuper AND NOT rolbypassrls AND NOT rolcreaterole AND NOT rolcreatedb)
                AND NOT EXISTS (
                    SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                    WHERE n.nspname=current_schema() AND c.relkind IN ('r','p')
                        AND (c.relname='tenant_operating_profiles' OR (
                            c.relname ~ '^(transport|fleet|commercial|digital|analytics|integration|branch_operating)_'
                            AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='tenant_id' AND NOT a.attisdropped)
                            AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='branch_id' AND NOT a.attisdropped)
                        ))
                        AND (NOT c.relrowsecurity OR pg_has_role(current_user,c.relowner,'MEMBER')
                            OR ARRAY(SELECT p.polname::text || ':' || p.polcmd::text FROM pg_policy p
                                WHERE p.polrelid=c.oid AND p.polpermissive ORDER BY p.polname::text COLLATE "C")
                               <> CASE c.relname
                                WHEN 'tenant_operating_profiles' THEN ARRAY['tmsone_tenant_scope:*']
                                WHEN 'transport_border_checkpoint_actions' THEN
                                    ARRAY['tmsone_branch_scope:r','transport_border_checkpoint_actor:a']
                                WHEN 'transport_multimodal_shipments' THEN
                                    ARRAY['multimodal_shipment_branch_create:a','multimodal_shipment_branch_read:r','multimodal_shipment_branch_update:w']
                                WHEN 'transport_multimodal_milestones' THEN
                                    ARRAY['multimodal_milestones_branch_create:a','multimodal_milestones_branch_read:r']
                                WHEN 'transport_multimodal_main_costs' THEN
                                    ARRAY['multimodal_main_cost_create:a','multimodal_main_cost_read:r','multimodal_main_cost_update:w']
                                ELSE ARRAY['tmsone_branch_scope:*'] END)
                )
            """,Boolean.class));
        if (!databaseReady) throw new IllegalStateException("Production database is missing release provisioning or tenant isolation");
    }
}
