ALTER TABLE digital_print_templates ADD COLUMN variant boolean NOT NULL DEFAULT false;

DROP INDEX digital_print_templates_one_published_idx;

CREATE UNIQUE INDEX digital_print_templates_one_published_idx
    ON digital_print_templates (tenant_id, branch_id, document_type, customer_id) NULLS NOT DISTINCT
    WHERE published_layout IS NOT NULL AND NOT variant;
