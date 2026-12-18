ALTER TABLE commercial_invoices
    ADD COLUMN document_regime varchar(12) NOT NULL DEFAULT 'LEGACY'
        CHECK (document_regime IN ('LEGACY','UAE_VAT','COMMERCIAL')),
    ADD COLUMN seller_address varchar(500),
    ADD COLUMN customer_address varchar(500),
    ADD COLUMN customer_registered boolean,
    ADD COLUMN tax_issue_on date;

ALTER TABLE commercial_invoices ADD CONSTRAINT commercial_issued_vat_parties CHECK (
    document_regime <> 'UAE_VAT' OR status <> 'ISSUED' OR (
        currency='AED' AND tax_issue_on IS NOT NULL
        AND seller_address IS NOT NULL AND length(btrim(seller_address)) > 0
        AND seller_tax_id IS NOT NULL AND seller_tax_id ~ '^[0-9]{15}$'
        AND customer_registered IS NOT NULL
        AND (NOT customer_registered OR (customer_address IS NOT NULL AND length(btrim(customer_address)) > 0
            AND customer_tax_id IS NOT NULL AND customer_tax_id ~ '^[0-9]{15}$'))
    )
);
