CREATE FUNCTION tmsone_commercial_master_defaults()
RETURNS TABLE(kind text, code text, name text, name_ar text, details jsonb)
LANGUAGE sql IMMUTABLE SET search_path = pg_catalog
AS $$
    SELECT 'CHARGE_CODE', d.code, d.name, d.name_ar,
        jsonb_build_object('unit',d.unit,'basis',d.basis,'usage',d.usage)
    FROM (VALUES
        ('BASE','Transport service','خدمة النقل','TRIP','PER_TRIP','SELL'),
        ('FUEL_SURCHARGE','Fuel surcharge','رسوم الوقود','PERCENT','PERCENT','SELL'),
        ('WAITING','Waiting','الانتظار','SERVICE','FIXED','SELL'),
        ('DETENTION','Detention','الاحتجاز','SERVICE','FIXED','SELL'),
        ('TOLL','Toll','رسوم الطرق','SERVICE','FIXED','SELL'),
        ('LOADING','Loading','التحميل','SERVICE','FIXED','SELL'),
        ('UNLOADING','Unloading','التفريغ','SERVICE','FIXED','SELL'),
        ('OTHER','Other service','خدمة أخرى','SERVICE','FIXED','SELL'),
        ('TOLL_RECOVERY','Toll recovery','استرداد رسوم الطرق','SERVICE','FIXED','SELL'),
        ('BORDER_CLEARANCE','Border clearance','التخليص الحدودي','SERVICE','FIXED','SELL'),
        ('NIGHT_DELIVERY','Night delivery','التسليم الليلي','SERVICE','FIXED','SELL'),
        ('CARRIER_HAULAGE','Carrier haulage','نقل بواسطة متعهد','TRIP','PER_TRIP','BUY')
    ) AS d(code,name,name_ar,unit,basis,usage)
    UNION ALL
    SELECT 'EXPENSE_CODE', d.code, d.name, d.name_ar, jsonb_build_object('costCategory',d.category)
    FROM (VALUES
        ('FUEL','Fuel','الوقود','FUEL'),
        ('DRIVER','Driver pay and allowances','أجور وبدلات السائق','DRIVER'),
        ('MAINTENANCE','Maintenance','الصيانة','MAINTENANCE'),
        ('PARTS','Parts','قطع الغيار','PARTS'),
        ('LABOUR','Workshop labour','عمالة الورشة','LABOUR'),
        ('TYRES','Tyres','الإطارات','TYRES'),
        ('TOLLS','Road tolls','رسوم الطرق','TOLLS'),
        ('SUBCONTRACTOR','Subcontracted transport','النقل بالتعاقد الفرعي','SUBCONTRACTOR'),
        ('LOADING','Loading cost','تكلفة التحميل','LOADING'),
        ('UNLOADING','Unloading cost','تكلفة التفريغ','UNLOADING'),
        ('INSURANCE','Insurance','التأمين','INSURANCE'),
        ('LEASE_DEPRECIATION','Lease and depreciation','الإيجار والإهلاك','LEASE_DEPRECIATION'),
        ('OWNERSHIP','Ownership','الملكية','OWNERSHIP'),
        ('OTHER','Other expense','مصروف آخر','OTHER'),
        ('FINES','Fines','الغرامات','OTHER'),
        ('TOLL_EXPENSE','Toll expense','مصروف رسوم الطرق','TOLLS')
    ) AS d(code,name,name_ar,category)
$$;

INSERT INTO master_data_records(tenant_id,branch_id,kind,code,name,name_ar,details)
SELECT b.tenant_id,b.id,d.kind,d.code,d.name,d.name_ar,d.details
FROM branches b CROSS JOIN tmsone_commercial_master_defaults() d
ON CONFLICT(tenant_id,branch_id,kind,code) DO NOTHING;

CREATE FUNCTION tmsone_seed_commercial_branch_masters() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog
AS $$
BEGIN
    INSERT INTO public.master_data_records(tenant_id,branch_id,kind,code,name,name_ar,details)
    SELECT NEW.tenant_id,NEW.id,d.kind,d.code,d.name,d.name_ar,d.details
    FROM public.tmsone_commercial_master_defaults() d
    ON CONFLICT(tenant_id,branch_id,kind,code) DO NOTHING;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION tmsone_seed_commercial_branch_masters() FROM PUBLIC;
CREATE TRIGGER tmsone_commercial_branch_masters AFTER INSERT ON branches
    FOR EACH ROW EXECUTE FUNCTION tmsone_seed_commercial_branch_masters();

ALTER TABLE commercial_rate_accessorials
    DROP CONSTRAINT commercial_rate_accessorials_code_check,
    ALTER COLUMN code TYPE varchar(40),
    ADD CONSTRAINT commercial_rate_accessorials_code_shape CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,39}$');

ALTER TABLE commercial_invoice_lines
    DROP CONSTRAINT commercial_invoice_lines_charge_code_check,
    ALTER COLUMN charge_code TYPE varchar(40),
    ADD CONSTRAINT commercial_invoice_lines_charge_code_shape CHECK (charge_code ~ '^[A-Z0-9][A-Z0-9_.-]{0,39}$'),
    ADD COLUMN charge_master_snapshot jsonb;

ALTER TABLE commercial_cost_actuals ADD COLUMN expense_code varchar(40),
    ADD CONSTRAINT commercial_cost_actuals_expense_code_shape
        CHECK (expense_code IS NULL OR expense_code ~ '^[A-Z0-9][A-Z0-9_.-]{0,39}$');

CREATE TABLE commercial_accounting_mappings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    provider varchar(14) NOT NULL CHECK (provider IN ('NETSUITE','ZOHO_BOOKS')),
    destination varchar(80) NOT NULL,
    document_type varchar(14) NOT NULL CHECK (document_type IN ('INVOICE','CREDIT_NOTE','VENDOR_BILL','EXPENSE')),
    source_kind varchar(14) NOT NULL CHECK (source_kind IN ('CHARGE_CODE','EXPENSE_CODE','CUSTOMER','CARRIER','TAX','DIMENSION')),
    source_code varchar(80) NOT NULL,
    target_type varchar(10) NOT NULL CHECK (target_type IN ('ITEM','ACCOUNT','CUSTOMER','VENDOR','TAX','DIMENSION')),
    external_id varchar(100) NOT NULL,
    account_id varchar(100),
    effective_from date NOT NULL,
    effective_until date,
    active boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    UNIQUE (tenant_id,branch_id,provider,destination,document_type,source_kind,source_code,effective_from),
    CHECK (effective_until IS NULL OR effective_until >= effective_from)
);

SELECT tmsone_apply_branch_policies();
