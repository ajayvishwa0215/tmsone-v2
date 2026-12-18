CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE tenants (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(40) NOT NULL UNIQUE,
    name varchar(180) NOT NULL,
    name_ar varchar(180),
    country_code char(2) NOT NULL DEFAULT 'AE',
    timezone varchar(80) NOT NULL DEFAULT 'Asia/Dubai',
    currency char(3) NOT NULL DEFAULT 'AED',
    money_decimals smallint NOT NULL DEFAULT 2 CHECK (money_decimals BETWEEN 0 AND 4),
    default_locale varchar(5) NOT NULL DEFAULT 'en' CHECK (default_locale IN ('en','ar')),
    tax_rate numeric(7,4) NOT NULL DEFAULT 5 CHECK (tax_rate BETWEEN 0 AND 100),
    logo_object_key text,
    status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('PROVISIONING','ACTIVE','SUSPENDED','CLOSED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE branches (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    name_ar varchar(180),
    emirate varchar(80),
    timezone varchar(80) NOT NULL DEFAULT 'Asia/Dubai',
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, code),
    UNIQUE (tenant_id, id)
);
CREATE INDEX branches_tenant_active_idx ON branches (tenant_id, active);

CREATE TABLE app_users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    username varchar(120) NOT NULL,
    username_normalized varchar(120) NOT NULL UNIQUE,
    email varchar(254),
    display_name varchar(180) NOT NULL,
    display_name_ar varchar(180),
    password_hash varchar(255) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'INVITED' CHECK (status IN ('INVITED','ACTIVE','LOCKED','DISABLED')),
    failed_login_count integer NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until timestamptz,
    password_changed_at timestamptz,
    last_login_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX app_users_email_normalized_uq ON app_users (lower(email)) WHERE email IS NOT NULL;

CREATE TABLE tenant_memberships (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    user_id uuid NOT NULL REFERENCES app_users(id),
    default_branch_id uuid,
    status varchar(20) NOT NULL DEFAULT 'INVITED' CHECK (status IN ('INVITED','ACTIVE','SUSPENDED','REMOVED')),
    joined_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, user_id),
    UNIQUE (tenant_id, id),
    FOREIGN KEY (tenant_id, default_branch_id) REFERENCES branches(tenant_id, id)
);
CREATE INDEX memberships_user_status_idx ON tenant_memberships (user_id, status);

CREATE TABLE roles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    code varchar(60) NOT NULL,
    name varchar(120) NOT NULL,
    name_ar varchar(120),
    description text,
    system_template boolean NOT NULL DEFAULT false,
    locked_template boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, code),
    UNIQUE (tenant_id, id)
);

CREATE TABLE permission_catalog (
    permission_key varchar(120) PRIMARY KEY,
    module_key varchar(60) NOT NULL,
    action_key varchar(40) NOT NULL,
    description varchar(240) NOT NULL,
    sensitive boolean NOT NULL DEFAULT false,
    UNIQUE (module_key, action_key)
);

CREATE TABLE role_permissions (
    tenant_id uuid NOT NULL,
    role_id uuid NOT NULL,
    permission_key varchar(120) NOT NULL REFERENCES permission_catalog(permission_key),
    granted_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (role_id, permission_key),
    FOREIGN KEY (tenant_id, role_id) REFERENCES roles(tenant_id, id)
);

CREATE TABLE membership_roles (
    tenant_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    role_id uuid NOT NULL,
    assigned_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (membership_id, role_id),
    FOREIGN KEY (tenant_id, membership_id) REFERENCES tenant_memberships(tenant_id, id),
    FOREIGN KEY (tenant_id, role_id) REFERENCES roles(tenant_id, id)
);

CREATE TABLE tenant_auth_policies (
    tenant_id uuid PRIMARY KEY REFERENCES tenants(id),
    min_password_length smallint NOT NULL DEFAULT 10 CHECK (min_password_length BETWEEN 8 AND 64),
    require_uppercase boolean NOT NULL DEFAULT true,
    require_lowercase boolean NOT NULL DEFAULT true,
    require_number boolean NOT NULL DEFAULT true,
    require_special boolean NOT NULL DEFAULT false,
    password_expiry_days integer CHECK (password_expiry_days IS NULL OR password_expiry_days BETWEEN 1 AND 730),
    max_failed_attempts smallint NOT NULL DEFAULT 5 CHECK (max_failed_attempts BETWEEN 3 AND 20),
    lockout_minutes smallint NOT NULL DEFAULT 15 CHECK (lockout_minutes BETWEEN 1 AND 1440),
    session_minutes smallint NOT NULL DEFAULT 60 CHECK (session_minutes BETWEEN 5 AND 1440),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE audit_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid REFERENCES tenants(id),
    actor_user_id uuid REFERENCES app_users(id),
    event_key varchar(120) NOT NULL,
    entity_type varchar(80),
    entity_id varchar(100),
    outcome varchar(20) NOT NULL DEFAULT 'SUCCESS',
    ip_address inet,
    user_agent text,
    detail jsonb NOT NULL DEFAULT '{}'::jsonb,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_tenant_time_idx ON audit_events (tenant_id, occurred_at DESC);
CREATE INDEX audit_actor_time_idx ON audit_events (actor_user_id, occurred_at DESC);

CREATE TABLE integration_connectors (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    connector_key varchar(80) NOT NULL,
    display_name varchar(160) NOT NULL,
    provider_type varchar(50) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','ACTIVE','PAUSED','ERROR')),
    config jsonb NOT NULL DEFAULT '{}'::jsonb,
    secret_reference varchar(240),
    last_success_at timestamptz,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, connector_key),
    UNIQUE (tenant_id, id)
);

CREATE TABLE integration_deliveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    connector_id uuid NOT NULL,
    direction varchar(10) NOT NULL CHECK (direction IN ('INBOUND','OUTBOUND')),
    message_type varchar(100) NOT NULL,
    idempotency_key varchar(180),
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','PROCESSING','RETRY','SUCCEEDED','FAILED','DEAD_LETTER')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz,
    payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz,
    FOREIGN KEY (tenant_id, connector_id) REFERENCES integration_connectors(tenant_id, id),
    UNIQUE (tenant_id, idempotency_key)
);
CREATE INDEX integration_retry_idx ON integration_deliveries (status, next_attempt_at) WHERE status IN ('PENDING','RETRY');

INSERT INTO permission_catalog (permission_key, module_key, action_key, description, sensitive)
SELECT m.module_key || '.' || a.action_key, m.module_key, a.action_key, a.description,
       a.action_key IN ('approve','dispatch','post','reverse','delete','configure')
FROM (VALUES
    ('control_tower'),('transport'),('fleet'),('fleet_care'),('finance'),('digital'),('analytics'),('iam'),('integrations'),('settings')
) AS m(module_key)
CROSS JOIN (VALUES
    ('view','View records'),('create','Create records'),('update','Update records'),('delete','Delete records'),
    ('approve','Approve workflow'),('dispatch','Dispatch trip'),('post','Post financial transaction'),
    ('reverse','Reverse posted transaction'),('export','Export data'),('configure','Configure module')
) AS a(action_key, description);

INSERT INTO tenants (code, name, name_ar, country_code, timezone, currency, default_locale)
VALUES
    ('GULF-TRANS', 'Gulf Transport Co.', 'شركة الخليج للنقل', 'AE', 'Asia/Dubai', 'AED', 'en'),
    ('DESERT-LINE', 'Desert Line Logistics', 'ديزرت لاين للخدمات اللوجستية', 'AE', 'Asia/Dubai', 'AED', 'ar');
INSERT INTO tenant_auth_policies (tenant_id)
SELECT id FROM tenants;
INSERT INTO branches (tenant_id, code, name, name_ar, emirate)
SELECT id, 'DXB', 'Dubai Operations', 'عمليات دبي', 'Dubai' FROM tenants WHERE code = 'GULF-TRANS';
INSERT INTO branches (tenant_id, code, name, name_ar, emirate)
SELECT id, 'AUH', 'Abu Dhabi Operations', 'عمليات أبوظبي', 'Abu Dhabi' FROM tenants WHERE code = 'GULF-TRANS';
INSERT INTO branches (tenant_id, code, name, name_ar, emirate)
SELECT id, 'SHJ', 'Sharjah Operations', 'عمليات الشارقة', 'Sharjah' FROM tenants WHERE code = 'DESERT-LINE';