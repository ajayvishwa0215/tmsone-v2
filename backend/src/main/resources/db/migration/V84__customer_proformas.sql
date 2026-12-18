INSERT INTO number_series_catalog(code,name,name_ar,prefix,padding,start_value,display_order)
VALUES ('PROFORMA','Proforma invoice','فاتورة مبدئية','PF-',6,1,30);

CREATE TABLE commercial_proformas (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    client_token uuid NOT NULL,
    reference varchar(48) NOT NULL,
    customer_id uuid NOT NULL,
    customer_name varchar(180) NOT NULL,
    header varchar(180),
    currency char(3) NOT NULL,
    document_on date NOT NULL,
    net_amount numeric(17,2) NOT NULL CHECK (net_amount >= 0),
    tax_amount numeric(17,2) NOT NULL CHECK (tax_amount >= 0),
    total_amount numeric(17,2) NOT NULL CHECK (total_amount = net_amount + tax_amount),
    request jsonb NOT NULL,
    snapshot jsonb NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CONVERTED','CANCELLED')),
    invoice_id uuid,
    cancelled_reason varchar(500),
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    closed_by uuid REFERENCES app_users(id),
    closed_at timestamptz,
    FOREIGN KEY (tenant_id,branch_id,customer_id) REFERENCES transport_customers(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,invoice_id) REFERENCES commercial_invoices(tenant_id,branch_id,id),
    UNIQUE (tenant_id, reference),
    UNIQUE (tenant_id,branch_id,created_by,client_token),
    CHECK ((status='CONVERTED')=(invoice_id IS NOT NULL)),
    CHECK ((status='CANCELLED')=(cancelled_reason IS NOT NULL)),
    CHECK ((status='OPEN' AND closed_at IS NULL AND closed_by IS NULL)
           OR (status<>'OPEN' AND closed_at IS NOT NULL AND closed_by IS NOT NULL))
);

CREATE INDEX commercial_proforma_register_idx ON commercial_proformas(tenant_id,branch_id,created_at DESC,id);
CREATE TRIGGER assign_document_reference BEFORE INSERT ON commercial_proformas
    FOR EACH ROW EXECUTE FUNCTION tmsone_assign_number('PROFORMA','reference');

SELECT tmsone_apply_branch_policies();

CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE ON commercial_proformas
    FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('PROFORMA',
        'SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch,
            ($1).id AS _record, ($1).reference AS reference, ($1).status AS status, ($1).document_on AS document_on,
            ($1).net_amount AS net_amount, ($1).tax_amount AS tax_amount, ($1).total_amount AS total_amount,
            ($1).invoice_id AS invoice_id, ($1).cancelled_reason AS cancelled_reason) r', '');
