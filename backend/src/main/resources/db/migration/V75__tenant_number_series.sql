CREATE TABLE number_series_catalog (
    code varchar(32) PRIMARY KEY,
    name varchar(100) NOT NULL,
    name_ar varchar(100) NOT NULL,
    prefix varchar(15) NOT NULL,
    padding smallint NOT NULL,
    start_value bigint NOT NULL,
    display_order smallint NOT NULL UNIQUE
);

INSERT INTO number_series_catalog(code,name,name_ar,prefix,padding,start_value,display_order) VALUES
    ('ORDER','Transport order','أمر النقل','ORD-',4,2401,1),
    ('LOAD','Load plan','خطة الحمولة','LD-',4,5101,2),
    ('TRIP','Trip','الرحلة','TRP-',4,8801,3),
    ('INVOICE','Customer invoice','فاتورة العميل','INV-',4,6001,4),
    ('CREDIT_NOTE','Credit note','إشعار دائن','CRN-',4,1001,5),
    ('SETTLEMENT','Settlement','التسوية','SET-',4,7001,6),
    ('JOB_CARD','Workshop job card','بطاقة عمل الورشة','JC-',4,3001,7),
    ('SERVICE_SCHEDULE','Preventive service schedule','جدول الصيانة الوقائية','PM-',4,4001,8),
    ('PURCHASE_REQUEST','Purchase request','طلب الشراء','PR-',4,5001,9),
    ('PURCHASE_ORDER','Purchase order','أمر الشراء','PO-',4,5001,10),
    ('GOODS_RECEIPT','Goods receipt note','إشعار استلام البضائع','GRN-',6,1,11),
    ('COMPLIANCE','Compliance record','سجل الامتثال','FCR-',4,1001,12),
    ('CUSTOMER_REQUEST','Customer request','طلب العميل','REQ-',4,2401,13),
    ('CUSTOMER_MESSAGE','Customer message thread','محادثة العميل','MSG-',4,1001,14),
    ('CARRIER_TENDER','Carrier tender','مناقصة الناقل','TND-',4,7301,15);

CREATE TABLE tenant_number_series (
    tenant_id uuid NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    series_code varchar(32) NOT NULL REFERENCES number_series_catalog(code),
    prefix varchar(15) NOT NULL CHECK (prefix ~ '^[A-Z][A-Z0-9-]{0,14}$'),
    padding smallint NOT NULL CHECK (padding BETWEEN 1 AND 12),
    next_value bigint NOT NULL CHECK (next_value BETWEEN 1 AND 1000000000000),
    revision bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id,series_code)
);

CREATE TABLE tenant_issued_references (
    tenant_id uuid NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    reference varchar(48) NOT NULL,
    PRIMARY KEY (tenant_id,reference)
);

LOCK TABLE transport_orders,transport_loads,transport_trips,commercial_invoices,commercial_settlements,
    fleet_work_orders,fleet_service_schedules,fleet_parts_purchase_requests,fleet_stock_movements,
    fleet_compliance_records,digital_customer_requests,digital_customer_threads,digital_carrier_tenders
    IN ACCESS EXCLUSIVE MODE;

ALTER TABLE fleet_stock_movements ADD COLUMN receipt_number varchar(48);
UPDATE fleet_stock_movements SET receipt_number='GRN-' || upper(id::text) WHERE movement_type='RECEIPT';
ALTER TABLE fleet_stock_movements ADD CONSTRAINT stock_movement_receipt_number
    CHECK ((movement_type='RECEIPT') = (receipt_number IS NOT NULL));
CREATE UNIQUE INDEX fleet_stock_receipt_number_idx
    ON fleet_stock_movements(tenant_id,receipt_number) WHERE receipt_number IS NOT NULL;

-- Retain every issued identifier, including UUID-based receipts and custom legacy references.
-- The same ledger covers all series, so overlapping formats cannot produce duplicate identifiers.
CREATE TABLE number_series_legacy AS
    SELECT tenant_id,'ORDER' AS series_code,reference FROM transport_orders
    UNION ALL SELECT tenant_id,'LOAD',reference FROM transport_loads
    UNION ALL SELECT tenant_id,'TRIP',reference FROM transport_trips
    UNION ALL SELECT tenant_id,CASE WHEN document_type='CREDIT' THEN 'CREDIT_NOTE' ELSE 'INVOICE' END,reference FROM commercial_invoices
    UNION ALL SELECT tenant_id,'SETTLEMENT',reference FROM commercial_settlements
    UNION ALL SELECT tenant_id,'JOB_CARD',code FROM fleet_work_orders
    UNION ALL SELECT tenant_id,'SERVICE_SCHEDULE',code FROM fleet_service_schedules
    UNION ALL SELECT tenant_id,'PURCHASE_REQUEST',code FROM fleet_parts_purchase_requests
    UNION ALL SELECT tenant_id,'PURCHASE_ORDER',purchase_order_no FROM fleet_parts_purchase_requests WHERE purchase_order_no IS NOT NULL
    UNION ALL SELECT tenant_id,'GOODS_RECEIPT',receipt_number FROM fleet_stock_movements WHERE receipt_number IS NOT NULL
    UNION ALL SELECT tenant_id,'COMPLIANCE',reference FROM fleet_compliance_records
    UNION ALL SELECT tenant_id,'CUSTOMER_REQUEST',reference FROM digital_customer_requests
    UNION ALL SELECT tenant_id,'CUSTOMER_MESSAGE',reference FROM digital_customer_threads
    UNION ALL SELECT tenant_id,'CARRIER_TENDER',reference FROM digital_carrier_tenders;

INSERT INTO tenant_issued_references(tenant_id,reference)
SELECT DISTINCT tenant_id,upper(reference) FROM number_series_legacy;

WITH legacy_values AS (
    SELECT l.tenant_id,l.series_code,max(substring(l.reference,length(c.prefix)+1)::bigint)+1 AS next_value
    FROM number_series_legacy l JOIN number_series_catalog c ON c.code=l.series_code
    WHERE upper(l.reference) ~ ('^' || c.prefix || '[0-9]{1,12}$')
    GROUP BY l.tenant_id,l.series_code
), legacy_sequences AS (
    SELECT 'ORDER' AS code,last_value+is_called::int AS next_value FROM transport_order_number
    UNION ALL SELECT 'LOAD',last_value+is_called::int FROM transport_load_number
    UNION ALL SELECT 'TRIP',last_value+is_called::int FROM transport_trip_number
    UNION ALL SELECT 'INVOICE',last_value+is_called::int FROM commercial_invoice_number
    UNION ALL SELECT 'CREDIT_NOTE',last_value+is_called::int FROM commercial_credit_number
    UNION ALL SELECT 'SETTLEMENT',last_value+is_called::int FROM commercial_settlement_number
    UNION ALL SELECT 'JOB_CARD',last_value+is_called::int FROM fleet_work_order_number
    UNION ALL SELECT 'SERVICE_SCHEDULE',last_value+is_called::int FROM fleet_service_number
    UNION ALL SELECT 'PURCHASE_REQUEST',last_value+is_called::int FROM fleet_parts_purchase_number
    UNION ALL SELECT 'PURCHASE_ORDER',last_value+is_called::int FROM fleet_parts_purchase_number
    UNION ALL SELECT 'COMPLIANCE',last_value+is_called::int FROM fleet_compliance_ref_seq
    UNION ALL SELECT 'CUSTOMER_REQUEST',last_value+is_called::int FROM digital_customer_request_number
    UNION ALL SELECT 'CUSTOMER_MESSAGE',last_value+is_called::int FROM digital_customer_thread_number
    UNION ALL SELECT 'CARRIER_TENDER',last_value+is_called::int FROM digital_tender_number
)
INSERT INTO tenant_number_series(tenant_id,series_code,prefix,padding,next_value)
SELECT t.id,c.code,c.prefix,c.padding,greatest(c.start_value,v.next_value,s.next_value)
FROM tenants t CROSS JOIN number_series_catalog c
LEFT JOIN legacy_values v ON (v.tenant_id,v.series_code)=(t.id,c.code)
LEFT JOIN legacy_sequences s ON s.code=c.code;

DROP TABLE number_series_legacy;

ALTER TABLE tenant_number_series ENABLE ROW LEVEL SECURITY;
CREATE POLICY number_series_tenant_scope ON tenant_number_series
    USING (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid);
ALTER TABLE tenant_issued_references ENABLE ROW LEVEL SECURITY;
CREATE POLICY issued_references_tenant_scope ON tenant_issued_references
    USING (tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE INSERT,UPDATE,DELETE ON number_series_catalog FROM tmsone_app;
        REVOKE DELETE ON tenant_number_series FROM tmsone_app;
        REVOKE UPDATE,DELETE ON tenant_issued_references FROM tmsone_app;
    END IF;
END
$$;

CREATE FUNCTION tmsone_format_number(prefix text, padding integer, value bigint) RETURNS text
LANGUAGE sql IMMUTABLE STRICT
SET search_path=pg_catalog
AS $$
    SELECT prefix || repeat('0',greatest(0,padding-length(value::text))) || value::text
$$;

CREATE FUNCTION tmsone_number_series_preview(p_tenant uuid, prefix text, padding integer, value bigint) RETURNS text
LANGUAGE plpgsql STABLE
SET search_path=pg_catalog
AS $$
DECLARE
    candidate text;
BEGIN
    WHILE value <= 999999999999 LOOP
        candidate := public.tmsone_format_number(prefix,padding,value);
        IF NOT EXISTS (
            SELECT 1 FROM public.tenant_issued_references WHERE tenant_id=p_tenant AND reference=candidate
        ) THEN
            RETURN candidate;
        END IF;
        value := value+1;
    END LOOP;
    RETURN NULL;
END
$$;

CREATE FUNCTION tmsone_initialize_number_series(p_tenant uuid, p_code text) RETURNS void
LANGUAGE sql
SET search_path=pg_catalog
AS $$
    INSERT INTO public.tenant_number_series(tenant_id,series_code,prefix,padding,next_value)
    SELECT p_tenant,code,prefix,padding,start_value FROM public.number_series_catalog WHERE code=p_code
    ON CONFLICT (tenant_id,series_code) DO NOTHING
$$;

CREATE FUNCTION tmsone_next_number(p_tenant uuid, p_code text) RETURNS text
LANGUAGE plpgsql
SET search_path=pg_catalog
AS $$
DECLARE
    series public.tenant_number_series%ROWTYPE;
    candidate text;
BEGIN
    PERFORM public.tmsone_initialize_number_series(p_tenant,p_code);
    SELECT * INTO STRICT series FROM public.tenant_number_series
    WHERE (tenant_id,series_code)=(p_tenant,p_code) FOR UPDATE;
    WHILE series.next_value <= 999999999999 LOOP
        candidate := public.tmsone_format_number(series.prefix,series.padding,series.next_value);
        series.next_value := series.next_value+1;
        INSERT INTO public.tenant_issued_references(tenant_id,reference) VALUES(p_tenant,candidate)
        ON CONFLICT (tenant_id,reference) DO NOTHING;
        IF FOUND THEN
            UPDATE public.tenant_number_series SET next_value=series.next_value
            WHERE (tenant_id,series_code)=(p_tenant,p_code);
            RETURN candidate;
        END IF;
    END LOOP;
    RAISE EXCEPTION 'Number series % is exhausted',p_code USING ERRCODE='22003';
END
$$;

CREATE FUNCTION tmsone_assign_number() RETURNS trigger
LANGUAGE plpgsql
SET search_path=pg_catalog
AS $$
DECLARE
    series_code text := TG_ARGV[0];
    target_column text := TG_ARGV[1];
    row_data jsonb := to_jsonb(NEW);
    reference text := row_data->>target_column;
BEGIN
    IF series_code='GOODS_RECEIPT' AND row_data->>'movement_type'<>'RECEIPT' THEN
        RETURN NEW;
    END IF;
    IF series_code='INVOICE' AND row_data->>'document_type'='CREDIT' THEN
        series_code := 'CREDIT_NOTE';
    END IF;
    IF reference IS NULL THEN
        NEW := jsonb_populate_record(NEW,jsonb_build_object(target_column,public.tmsone_next_number(NEW.tenant_id,series_code)));
    ELSE
        INSERT INTO public.tenant_issued_references(tenant_id,reference) VALUES(NEW.tenant_id,upper(reference));
    END IF;
    RETURN NEW;
END
$$;

DO $$
DECLARE
    target record;
BEGIN
    FOR target IN SELECT * FROM (VALUES
        ('transport_orders','reference','ORDER'),
        ('transport_loads','reference','LOAD'),
        ('transport_trips','reference','TRIP'),
        ('commercial_invoices','reference','INVOICE'),
        ('commercial_settlements','reference','SETTLEMENT'),
        ('fleet_work_orders','code','JOB_CARD'),
        ('fleet_service_schedules','code','SERVICE_SCHEDULE'),
        ('fleet_parts_purchase_requests','code','PURCHASE_REQUEST'),
        ('fleet_stock_movements','receipt_number','GOODS_RECEIPT'),
        ('fleet_compliance_records','reference','COMPLIANCE'),
        ('digital_customer_requests','reference','CUSTOMER_REQUEST'),
        ('digital_customer_threads','reference','CUSTOMER_MESSAGE'),
        ('digital_carrier_tenders','reference','CARRIER_TENDER')
    ) series(table_name,column_name,code)
    LOOP
        EXECUTE format('ALTER TABLE %I ALTER COLUMN %I DROP DEFAULT',target.table_name,target.column_name);
        EXECUTE format(
            'CREATE TRIGGER assign_document_reference BEFORE INSERT ON %I FOR EACH ROW EXECUTE FUNCTION tmsone_assign_number(%L,%L)',
            target.table_name,target.code,target.column_name);
    END LOOP;
END
$$;
