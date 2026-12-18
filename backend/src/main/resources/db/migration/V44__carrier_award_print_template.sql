ALTER TABLE digital_print_templates DROP CONSTRAINT digital_print_templates_document_type_check;
ALTER TABLE digital_print_templates ADD CONSTRAINT digital_print_templates_document_type_check CHECK (
    document_type IN ('TRIP_SHEET', 'INVOICE', 'CREDIT_NOTE', 'SETTLEMENT', 'JOB_CARD',
        'GOODS_RECEIPT', 'PURCHASE_REQUEST', 'PURCHASE_ORDER', 'CARRIER_AWARD')
);
