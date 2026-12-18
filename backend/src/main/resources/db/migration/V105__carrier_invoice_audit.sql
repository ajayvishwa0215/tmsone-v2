ALTER TABLE document_intake ADD COLUMN carrier_audit jsonb;

ALTER TABLE document_intake ADD CONSTRAINT document_intake_carrier_audit_kind_check
    CHECK (carrier_audit IS NULL OR (kind = 'CARRIER_INVOICE' AND jsonb_typeof(carrier_audit) = 'object'));

CREATE INDEX document_intake_carrier_audit_result_idx
    ON document_intake(tenant_id,branch_id,result_id)
    WHERE kind = 'CARRIER_INVOICE' AND result_id IS NOT NULL AND carrier_audit IS NOT NULL;
