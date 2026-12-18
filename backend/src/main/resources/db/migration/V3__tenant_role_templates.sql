CREATE FUNCTION seed_tenant_role_templates(target_tenant uuid)
RETURNS void
LANGUAGE SQL
AS $$
    INSERT INTO roles (tenant_id, code, name, name_ar, description, system_template, locked_template)
    SELECT target_tenant, template.code, template.name, template.name_ar, template.description, true, true
    FROM (VALUES
        ('TENANT_ADMIN', 'Tenant Administrator', 'مسؤول المستأجر', 'Manage users, roles and settings within this tenant'),
        ('DISPATCHER', 'Dispatcher', 'مسؤول الترحيل', 'Plan and dispatch trips, with access to the Control Tower and vehicle information'),
        ('FLEET_MANAGER', 'Fleet Manager', 'مدير الأسطول', 'Manage fleet assets, drivers and maintenance records'),
        ('FINANCE', 'Finance & Billing', 'المالية والفوترة', 'Review transport activity, manage financial records and export reports'),
        ('AUDITOR', 'Auditor', 'مدقق', 'Read-only access to tenant records and administration')
    ) AS template(code, name, name_ar, description)
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO role_permissions (tenant_id, role_id, permission_key)
    SELECT r.tenant_id, r.id, p.permission_key
    FROM roles r
    CROSS JOIN permission_catalog p
    WHERE r.tenant_id = target_tenant AND r.system_template AND r.locked_template
      AND (
        r.code = 'TENANT_ADMIN'
        OR (r.code = 'DISPATCHER' AND p.permission_key IN (
            'control_tower.view', 'fleet.view', 'transport.view', 'transport.create',
            'transport.update', 'transport.dispatch'
        ))
        OR (r.code = 'FLEET_MANAGER' AND p.permission_key IN (
            'control_tower.view', 'transport.view', 'fleet.view', 'fleet.create', 'fleet.update',
            'fleet_care.view', 'fleet_care.create', 'fleet_care.update'
        ))
        OR (r.code = 'FINANCE' AND p.permission_key IN (
            'control_tower.view', 'transport.view', 'finance.view', 'finance.create', 'finance.update',
            'finance.export', 'analytics.view', 'analytics.export'
        ))
        OR (r.code = 'AUDITOR' AND p.action_key = 'view')
      )
    ON CONFLICT (role_id, permission_key) DO NOTHING;
$$;

SELECT seed_tenant_role_templates(id) FROM tenants;
