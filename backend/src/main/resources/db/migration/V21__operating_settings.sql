CREATE TABLE tenant_operating_profiles (
    tenant_id uuid PRIMARY KEY REFERENCES tenants(id),
    tax_registration varchar(40),
    fiscal_start_month integer NOT NULL DEFAULT 1 CHECK (fiscal_start_month BETWEEN 1 AND 12),
    lease_cost_basis varchar(16) NOT NULL DEFAULT 'MONTHLY' CHECK (lease_cost_basis IN ('MONTHLY','PER_KM','FIXED')),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE branch_operating_settings (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    default_service varchar(25) NOT NULL CHECK (default_service IN ('STANDARD','EXPRESS','DEDICATED','MULTI_DROP','RETURN_LOAD','INTER_BRANCH','FULL_TRUCKLOAD','PART_LOAD','PRIMARY','SECONDARY','LAST_MILE')),
    default_purpose varchar(30) NOT NULL CHECK (default_purpose IN ('CUSTOMER_DELIVERY','PICKUP_DELIVERY','RETURN_BACKHAUL','INTER_BRANCH')),
    default_ownership varchar(16) NOT NULL CHECK (default_ownership IN ('OWNED','LEASED','SUBCONTRACTED')),
    default_driver_pay varchar(16) NOT NULL CHECK (default_driver_pay IN ('SALARY','PER_TRIP','PER_DAY','PER_KM','HOURLY')),
    default_rate_basis varchar(20) NOT NULL CHECK (default_rate_basis IN ('PER_TRIP','PER_KM','PER_TONNE','PER_PALLET','PER_DAY','FIXED_LANE','MIXED_TARIFF')),
    fuel_surcharge numeric(7,4) NOT NULL CHECK (fuel_surcharge BETWEEN 0 AND 100),
    payment_terms_days integer NOT NULL CHECK (payment_terms_days BETWEEN 0 AND 365),
    independent_approver boolean NOT NULL,
    approval_threshold numeric(16,2) NOT NULL CHECK (approval_threshold >= 0),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)
);
