ALTER TABLE fleet_stock_movements
    DROP CONSTRAINT fleet_stock_movements_movement_type_check,
    ALTER COLUMN movement_type TYPE varchar(20),
    ADD CHECK (movement_type IN ('RECEIPT','RESERVE','RELEASE','ISSUE','RETURN','QUARANTINE','PURCHASE_RETURN')),
    ADD COLUMN origin_receipt_id uuid,
    ADD COLUMN return_request_key uuid,
    ADD FOREIGN KEY (tenant_id,branch_id,origin_receipt_id) REFERENCES fleet_stock_movements(tenant_id,branch_id,id),
    ADD CHECK ((movement_type='PURCHASE_RETURN') = (origin_receipt_id IS NOT NULL AND return_request_key IS NOT NULL));

CREATE UNIQUE INDEX fleet_stock_supplier_return_request_key
    ON fleet_stock_movements (tenant_id,branch_id,return_request_key) WHERE return_request_key IS NOT NULL;
CREATE INDEX fleet_stock_supplier_return_receipt
    ON fleet_stock_movements (tenant_id,branch_id,origin_receipt_id) WHERE origin_receipt_id IS NOT NULL;

DROP TRIGGER tmsone_record_history ON fleet_spare_parts;
CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OR DELETE ON fleet_spare_parts
FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('SPARE_PART', $query$
    SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant,($1).branch_id AS _branch,($1).id AS _record,
      ($1).sku AS sku,($1).description AS description,($1).specification AS specification,($1).unit AS unit,
      ($1).reorder_level AS reorder_level,($1).part_type_id AS part_type_id) r
$query$, '');

DROP TRIGGER tmsone_record_history ON fleet_stock_movements;
CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OR DELETE ON fleet_stock_movements
FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('STOCK_MOVEMENT', $query$
    SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant,($1).branch_id AS _branch,($1).id AS _record,
      ($1).job_id AS job_id,($1).movement_type AS movement_type,($1).quantity AS quantity,
      ($1).unit_cost AS unit_cost,($1).value_amount AS value_amount,($1).posted_date AS posted_date,($1).supplier AS supplier,
      ($1).purchase_order AS purchase_order,($1).mechanic AS mechanic,($1).origin_issue_id AS origin_issue_id,
      ($1).origin_receipt_id AS origin_receipt_id,($1).request_id AS request_id,($1).return_condition AS return_condition,
      ($1).notes AS notes) r
$query$, '');
