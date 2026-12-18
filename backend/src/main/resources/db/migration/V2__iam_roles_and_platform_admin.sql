ALTER TABLE app_users
    ADD COLUMN is_platform_admin boolean NOT NULL DEFAULT false;

CREATE TABLE tenant_groups (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(40) NOT NULL UNIQUE,
    name varchar(180) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE tenants ADD COLUMN group_id uuid REFERENCES tenant_groups(id);
INSERT INTO tenant_groups (code, name) VALUES ('TMSONE-DEMO', 'tmsOne.ai Demo Group');
UPDATE tenants SET group_id = (SELECT id FROM tenant_groups WHERE code = 'TMSONE-DEMO');
ALTER TABLE tenants ALTER COLUMN group_id SET NOT NULL;

INSERT INTO roles (tenant_id, code, name, name_ar, description, system_template, locked_template)
SELECT t.id, 'TENANT_ADMIN', 'Tenant Administrator', 'مسؤول المستأجر',
       'Manage users, roles and settings within this tenant', true, true
FROM tenants t
ON CONFLICT (tenant_id, code) DO NOTHING;

INSERT INTO role_permissions (tenant_id, role_id, permission_key)
SELECT r.tenant_id, r.id, p.permission_key
FROM roles r
JOIN permission_catalog p ON true
WHERE r.code = 'TENANT_ADMIN'
ON CONFLICT DO NOTHING;

CREATE INDEX app_users_platform_admin_idx ON app_users (is_platform_admin) WHERE is_platform_admin;
