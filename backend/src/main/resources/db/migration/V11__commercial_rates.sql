CREATE TABLE commercial_contracts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    code varchar(40) NOT NULL,
    name varchar(180) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, customer_id) REFERENCES transport_customers (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, code)
);

CREATE TABLE commercial_rate_versions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    version_no integer NOT NULL CHECK (version_no >= 1),
    origin varchar(240) NOT NULL,
    destination varchar(240) NOT NULL,
    equipment varchar(25),
    service_type varchar(25),
    basis varchar(18) NOT NULL CHECK (basis IN ('PER_TRIP','PER_KM','PER_TONNE','PER_PALLET','PER_DAY','FIXED_LANE','MIXED_TARIFF')),
    currency char(3) NOT NULL,
    unit_rate numeric(16,4) NOT NULL CHECK (unit_rate >= 0),
    variable_km_rate numeric(16,4) NOT NULL DEFAULT 0 CHECK (variable_km_rate >= 0),
    minimum_charge numeric(16,2) NOT NULL DEFAULT 0 CHECK (minimum_charge >= 0),
    fuel_surcharge_pct numeric(7,4) NOT NULL DEFAULT 0 CHECK (fuel_surcharge_pct BETWEEN 0 AND 100),
    effective_from date NOT NULL,
    effective_to date CHECK (effective_to IS NULL OR effective_to >= effective_from),
    status varchar(12) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','IN_REVIEW','ACTIVE','SUSPENDED')),
    notes varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, contract_id) REFERENCES commercial_contracts (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, contract_id, version_no),
    CHECK (basis = 'MIXED_TARIFF' OR variable_km_rate = 0)
);

CREATE INDEX commercial_contract_customer_idx ON commercial_contracts (tenant_id, branch_id, customer_id);
CREATE INDEX commercial_rate_active_idx ON commercial_rate_versions (tenant_id, branch_id, contract_id, effective_from DESC)
    WHERE status = 'ACTIVE';

CREATE TABLE commercial_rate_accessorials (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    rate_version_id uuid NOT NULL,
    code varchar(15) NOT NULL CHECK (code IN ('WAITING','DETENTION','TOLL','LOADING','UNLOADING','OTHER')),
    amount numeric(16,2) NOT NULL CHECK (amount > 0),
    PRIMARY KEY (tenant_id, branch_id, rate_version_id, code),
    FOREIGN KEY (tenant_id, branch_id, rate_version_id) REFERENCES commercial_rate_versions (tenant_id, branch_id, id)
);

INSERT INTO commercial_contracts (tenant_id, branch_id, customer_id, code, name)
SELECT c.tenant_id, c.branch_id, c.id, d.contract_code, d.contract_name
FROM transport_customers c JOIN tenants t ON t.id=c.tenant_id
JOIN (VALUES
    ('ES-01','CTR-204','Emirates Steel domestic transport'),
    ('GF-11','CTR-188','Gulf Foods refrigerated transport'),
    ('AN-02','CTR-176','Al Noor domestic transport')
) d(customer_code,contract_code,contract_name) ON d.customer_code=c.code
WHERE t.code='GULF-TRANS';

INSERT INTO commercial_rate_versions (tenant_id, branch_id, contract_id, version_no, origin, destination,
    equipment, basis, currency, unit_rate, minimum_charge, fuel_surcharge_pct, effective_from, status, notes)
SELECT c.tenant_id, c.branch_id, c.id, 1, d.origin, d.destination, d.equipment, d.basis, t.currency, d.rate,
    d.minimum, d.surcharge, CURRENT_DATE - 30, d.status, 'Demonstration tariff'
FROM commercial_contracts c JOIN tenants t ON t.id=c.tenant_id
JOIN (VALUES
    ('CTR-204','Jebel Ali','Al Ain','FLATBED','PER_TRIP',5800,5000,11.5,'ACTIVE'),
    ('CTR-188','Dubai South','Sharjah','REEFER','PER_TONNE',540,3900,8.0,'ACTIVE'),
    ('CTR-176','Jebel Ali','Dubai Industrial City','FLATBED','PER_KM',9.20,3000,0,'DRAFT')
) d(code,origin,destination,equipment,basis,rate,minimum,surcharge,status) ON d.code=c.code;

INSERT INTO commercial_rate_accessorials (tenant_id, branch_id, rate_version_id, code, amount)
SELECT r.tenant_id, r.branch_id, r.id, 'LOADING', 150
FROM commercial_rate_versions r JOIN commercial_contracts c
ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.contract_id)
WHERE c.code='CTR-204';
