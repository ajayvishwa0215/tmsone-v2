CREATE INDEX commercial_invoice_lines_order_idx
    ON commercial_invoice_lines (tenant_id,branch_id,order_id);
