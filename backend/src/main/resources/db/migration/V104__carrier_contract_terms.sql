CREATE TABLE commercial_carrier_contract_terms (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    carrier_id uuid NOT NULL,
    reference varchar(120),
    effective_from date NOT NULL,
    effective_to date,
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    base_amount numeric(16,2) NOT NULL CHECK (base_amount >= 0),
    fuel_percent numeric(7,4) NOT NULL CHECK (fuel_percent BETWEEN 0 AND 100),
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, branch_id, carrier_id) REFERENCES digital_carriers (tenant_id, branch_id, id),
    UNIQUE (tenant_id, branch_id, id),
    CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX commercial_carrier_terms_effective_idx
    ON commercial_carrier_contract_terms (tenant_id, branch_id, carrier_id, effective_from DESC);

CREATE TABLE commercial_carrier_contract_accessorials (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    terms_id uuid NOT NULL,
    code varchar(40) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,39}$' AND code NOT IN ('BASE','FUEL_SURCHARGE')),
    amount numeric(16,2) NOT NULL CHECK (amount > 0),
    PRIMARY KEY (tenant_id, branch_id, terms_id, code),
    FOREIGN KEY (tenant_id, branch_id, terms_id) REFERENCES commercial_carrier_contract_terms (tenant_id, branch_id, id)
);

SELECT tmsone_apply_branch_policies();
