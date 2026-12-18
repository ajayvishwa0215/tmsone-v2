ALTER TABLE commercial_invoices
    ALTER COLUMN document_regime TYPE varchar(16),
    DROP CONSTRAINT commercial_invoices_document_regime_check,
    ADD CONSTRAINT commercial_invoices_document_regime_check
        CHECK (document_regime IN ('LEGACY','UAE_VAT','COMMERCIAL','CONFIGURED_TAX'));

ALTER TABLE commercial_invoice_lines ADD COLUMN tax_snapshot jsonb
    CHECK (tax_snapshot IS NULL OR (jsonb_typeof(tax_snapshot)='object'
        AND tax_snapshot ? 'components' AND jsonb_typeof(tax_snapshot->'components')='array'
        AND jsonb_array_length(tax_snapshot->'components') BETWEEN 1 AND 20));
