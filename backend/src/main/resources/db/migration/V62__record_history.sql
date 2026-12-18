-- Record-level changes are stored separately from existing business activity events.
CREATE TABLE record_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    record_kind varchar(32) NOT NULL,
    record_id uuid NOT NULL,
    action varchar(64) NOT NULL,
    actor_user_id uuid,
    actor_name varchar(180),
    browser varchar(16),
    platform varchar(16),
    changes jsonb NOT NULL CHECK (jsonb_typeof(changes)='array'),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX record_history_scope_record_idx
    ON record_history(tenant_id,branch_id,record_kind,record_id,occurred_at DESC,id DESC);
CREATE INDEX audit_events_entity_record_idx ON audit_events(tenant_id,entity_id,entity_type,occurred_at DESC,id DESC)
    WHERE entity_id IS NOT NULL;
ALTER TABLE record_history ENABLE ROW LEVEL SECURITY;
CREATE POLICY record_history_branch_read ON record_history FOR SELECT USING (
    tenant_id=nullif(current_setting('tmsone.tenant_id',true),'')::uuid
    AND branch_id=nullif(current_setting('tmsone.branch_id',true),'')::uuid
);
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE INSERT,UPDATE,DELETE,TRUNCATE ON record_history FROM tmsone_app;
        GRANT SELECT ON record_history TO tmsone_app;
    END IF;
END
$$;

INSERT INTO permission_catalog(permission_key,module_key,action_key,description,sensitive)
VALUES ('audit.history','audit','view','View record history within permitted workspaces',true)
ON CONFLICT(permission_key) DO NOTHING;

INSERT INTO role_permissions(tenant_id,role_id,permission_key)
SELECT tenant_id,id,'audit.history' FROM roles WHERE system_template AND code IN ('TENANT_ADMIN','AUDITOR')
ON CONFLICT(role_id,permission_key) DO NOTHING;

CREATE FUNCTION tmsone_record_change() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog
AS $$
DECLARE
    prior jsonb='{}'::jsonb;
    changed jsonb='{}'::jsonb;
    item jsonb;
    patch jsonb;
    identity jsonb;
    kind text=TG_ARGV[0];
    prefix text=TG_ARGV[2];
    actor uuid=nullif(current_setting('tmsone.actor_id',true),'')::uuid;
    actor_display text;
    operation text;
BEGIN
    IF TG_OP<>'INSERT' THEN
        EXECUTE TG_ARGV[1] INTO prior USING OLD;
    END IF;
    IF TG_OP<>'DELETE' THEN
        EXECUTE TG_ARGV[1] INTO changed USING NEW;
    END IF;
    identity=CASE WHEN TG_OP='DELETE' THEN prior ELSE changed END;
    IF identity->>'_branch' IS NULL THEN
        RETURN NULL;
    END IF;
    IF kind='RESOURCE' THEN kind=identity->>'_kind'; END IF;
    prior=prior-ARRAY['_tenant','_branch','_record','_kind'];
    changed=changed-ARRAY['_tenant','_branch','_record','_kind'];
    -- Master details become individual fields. Device identifiers and SIM numbers stay in the restricted register.
    IF TG_TABLE_NAME='master_data_records' THEN
        SELECT coalesce(jsonb_object_agg('details.'||key,value),'{}'::jsonb) INTO item
        FROM jsonb_each(coalesce(prior->'details','{}'::jsonb)-ARRAY['imei','serial','simNumber']);
        prior=(prior-'details')||item;
        SELECT coalesce(jsonb_object_agg('details.'||key,value),'{}'::jsonb) INTO item
        FROM jsonb_each(coalesce(changed->'details','{}'::jsonb)-ARRAY['imei','serial','simNumber']);
        changed=(changed-'details')||item;
    END IF;

    SELECT jsonb_agg(jsonb_build_object('field',CASE WHEN prefix='' THEN diff.key ELSE prefix||'.'||diff.key END,
        'before',diff.before_value,'after',diff.after_value) ORDER BY diff.key) INTO patch
    FROM (
        SELECT coalesce(a.key,b.key) AS key,a.value AS before_value,b.value AS after_value
        FROM jsonb_each(jsonb_strip_nulls(prior)) a FULL JOIN jsonb_each(jsonb_strip_nulls(changed)) b USING(key)
        WHERE a.value IS DISTINCT FROM b.value
    ) diff;
    IF patch IS NULL THEN RETURN NULL; END IF;

    operation=CASE
        WHEN TG_OP='INSERT' THEN 'CREATED'
        WHEN TG_OP='DELETE' THEN 'REMOVED'
        WHEN prior->'status' IS DISTINCT FROM changed->'status' THEN coalesce(changed->>'status','UPDATED')
        WHEN prior->'active' IS DISTINCT FROM changed->'active' THEN CASE WHEN changed->>'active'='true' THEN 'ACTIVATED' ELSE 'DEACTIVATED' END
        ELSE 'UPDATED'
    END;
    IF prefix='execution' THEN operation=coalesce(identity->>'event_type',operation); END IF;
    IF actor IS NOT NULL THEN
        SELECT display_name INTO actor_display FROM public.app_users WHERE id=actor;
    END IF;
    INSERT INTO public.record_history(tenant_id,branch_id,record_kind,record_id,action,actor_user_id,actor_name,browser,platform,changes)
    VALUES ((identity->>'_tenant')::uuid,(identity->>'_branch')::uuid,kind,(identity->>'_record')::uuid,
        CASE WHEN prefix='' THEN operation ELSE upper(prefix)||'.'||operation END,
        actor,actor_display,nullif(current_setting('tmsone.audit_browser',true),''),
        nullif(current_setting('tmsone.audit_platform',true),''),patch);
    RETURN NULL;
END
$$;
REVOKE ALL ON FUNCTION tmsone_record_change() FROM PUBLIC;

DO $$
DECLARE
    settings record;
    field text;
    parts text;
    projection text;
BEGIN
    -- Each source declares its permitted fields. Content, secrets and attachment bodies are never projected.
    FOR settings IN SELECT * FROM (VALUES
            ('master_data_records','MASTER','id','','code name name_ar active details'),
            ('transport_customers','CUSTOMER','id','','code name contact email phone billing_address trn credit_terms_days sla_notes notification_preference active'),
            ('transport_resources','RESOURCE','id','','code name equipment capacity_tonnes capacity_pallets expiry_date availability ownership in_service_date acquisition_cost odometer_km vehicle_class insurance_expiry configuration qualification medical_expiry pay_basis pay_rate fleet_availability_state fuel_type cargo_volume_cbm road_height_m road_width_m road_length_m road_gross_tonnes road_axle_tonnes road_axles inside_length_cm inside_width_cm inside_height_cm door_width_cm door_height_cm licence_class shift_start shift_end default_vehicle_id'),
            ('transport_orders','ORDER','id','','reference status customer_id customer_reference pickup_location delivery_location pickup_at delivery_at cargo_description quantity unit weight_tonnes equipment service_type rate pickup_contact delivery_contact priority instructions load_id trip_id original_trip_id master_data'),
            ('transport_loads','LOAD','id','','reference name vehicle_id equipment capacity_tonnes status total_weight_tonnes total_quantity total_rate'),
            ('transport_trips','TRIP','id','','reference status load_id cargo_description quantity unit weight_tonnes equipment rate vehicle_id trailer_id driver_id helper_id planned_dispatch_at purpose notes estimated_fuel estimated_driver_pay estimated_tolls estimated_other latest_eta container_id container_code'),
            ('transport_routes','TRIP','trip_id','route','route_name distance_km duration_minutes tolls fuel empty_km objective'),
            ('transport_stops','TRIP','trip_id','stop','sequence type location location_id appointment_at dwell_minutes load_action quantity contact instructions status arrived_at completed_at'),
            ('transport_events','TRIP','trip_id','execution','event_type note occurred_at eta reason_code_id'),
            ('transport_pods','POD','id','','trip_id order_id receiver delivered_at condition signature notes delivered_quantity reference file_name reason_code_id'),
            ('transport_partial_deliveries','PARTIAL_POD','id','','trip_id order_id receiver delivered_at signature notes delivered_quantity reference file_name reason_code_id'),
            ('commercial_contracts','CONTRACT','id','','code name customer_id'),
            ('commercial_rate_versions','RATE','id','','contract_id version_no origin destination equipment service_type basis currency unit_rate variable_km_rate minimum_charge fuel_surcharge_pct effective_from effective_to status notes lane_id origin_zone_id destination_zone_id minimum_tonnes below_tonnes'),
            ('commercial_rate_accessorials','RATE','rate_version_id','accessorial','code amount'),
            ('commercial_invoices','INVOICE','id','','reference customer_id customer_name seller_name document_type credit_of status currency tax_rate service_on invoice_on due_on purchase_reference notes net_amount tax_amount total_amount approved_at issued_at export_reference seller_address customer_address customer_registered document_regime'),
            ('commercial_invoice_lines','INVOICE','invoice_id','line','line_no charge_code description quantity unit_price net_amount tax_amount pricing_basis pricing_source'),
            ('commercial_settlements','SETTLEMENT','id','','reference trip_id vehicle_id driver_id payee_type payee_name status currency service_on pay_basis units unit_rate base_amount allowances deductions net_amount source_reference notes approved_at settled_at payment_reference export_reference carrier_id settlement_cycle payment_due_on driver_split_basis carrier_terms_days'),
            ('commercial_cost_actuals','COST','id','','trip_id vehicle_id category incurred_on amount reference notes reversal_of expense_code'),
            ('commercial_accounting_mappings','ACCOUNTING_MAPPING','id','','provider destination document_type source_kind source_code target_type external_id account_id effective_from effective_until active'),
            ('fleet_compliance_records','COMPLIANCE','id','','resource_id reference record_type requirement due_date valid_until priority status owner external_reference notes blocking document_type_id'),
            ('fleet_work_orders','WORKSHOP_JOB','id','','vehicle_id code category description priority odometer_km reported_by workshop mechanic bay target_date estimated_labour estimated_parts actual_labour actual_other blocks_dispatch status notes completion_note opened_at started_at finished_at severity driver_id replacement_vehicle_id trip_id'),
            ('fleet_service_schedules','WORKSHOP_SCHEDULE','id','','vehicle_id code package due_date due_odometer_km workshop bay notes status work_order_id'),
            ('fleet_spare_parts','SPARE_PART','id','','sku description specification unit reorder_level'),
            ('fleet_parts_purchase_requests','PURCHASE_REQUEST','id','','code part_id store_id job_id quantity received required_date suggested_supplier reason status decision_note purchase_order_no ordered_supplier ordered_unit_price ordered_currency ordered_on'),
            ('fleet_stock_movements','STOCK_MOVEMENT','id','','job_id movement_type quantity unit_cost value_amount posted_date supplier purchase_order mechanic origin_issue_id request_id return_condition notes'),
            ('fleet_tyres','TYRE','id','','serial brand_model tyre_size purchased_on purchase_cost initial_tread_mm last_tread_mm supplier store_location status last_condition'),
            ('fleet_fuel_fills','FUEL_FILL','id','','vehicle_id trip_id driver_id import_id filled_at fuel_type fill_level litres price_per_litre total_amount odometer_km source receipt_reference notes review_state review_notes'),
            ('fleet_fuel_imports','FUEL_IMPORT','id','','provider statement_reference from_date to_date filename posted_count duplicate_count'),
            ('digital_carriers','CARRIER','id','','code name contact_name email phone service_regions services licence_expires_on insurance_expires_on status payment_terms_days equipment_capabilities handles_dangerous_goods cross_border temperature_monitoring'),
            ('digital_carrier_capacity','CARRIER','carrier_id','capacity','origin destination equipment available_from available_until units payload_tonnes status'),
            ('digital_carrier_tenders','TENDER','id','','trip_id reference origin destination cargo_summary weight_tonnes equipment pickup_at response_due_at budget currency requirements status'),
            ('digital_tender_responses','TENDER','tender_id','response','carrier_id revision decision quoted_rate capacity_id vehicle_reference availability revised_pickup_at notes'),
            ('digital_documents','DOCUMENT','id','','title kind link_type link_id audience carrier_recipient_id expires_on notes status current_revision'),
            ('digital_document_revisions','DOCUMENT','document_id','revision','revision filename content_type change_note'),
            ('digital_print_templates','TEMPLATE','id','','document_type customer_id name version published_version variant'),
            ('digital_customer_requests','PORTAL_REQUEST','id','','customer_id reference customer_reference pickup_location delivery_location pickup_at delivery_at cargo_description quantity unit weight_tonnes equipment service_type target_rate approved_rate priority status version order_id'),
            ('digital_partner_accounts','PARTNER','id','','membership_id kind subject_id status'),
            ('integration_connectors','CONNECTOR','id','','connector_key display_name provider_type status'),
            ('integration_deliveries','INTEGRATION_DELIVERY','id','','connector_id direction message_type status attempts next_attempt_at execution_mode source_event_id completed_at'),
            ('branch_operating_settings','SETTINGS','branch_id','','default_service default_purpose default_ownership default_driver_pay default_rate_basis fuel_surcharge payment_terms_days independent_approver approval_threshold settlement_cycle'),
            ('integration_map_settings','SETTINGS','branch_id','maps','routing_enabled geocoding_enabled'),
            ('fleet_compliance_rules','SETTINGS','branch_id','compliance','reminder_days attention_days urgent_days block_expired_documents block_critical_defects require_closure_evidence')
    ) AS capture(table_name,record_kind,record_key,prefix,fields)
    LOOP
        parts=format('($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).%I AS _record',settings.record_key);
        IF settings.record_kind='RESOURCE' THEN parts=parts||', ($1).kind AS _kind'; END IF;
        FOREACH field IN ARRAY string_to_array(settings.fields,' ')
        LOOP
            IF NOT EXISTS (
                SELECT 1 FROM pg_attribute
                WHERE attrelid=format('public.%I',settings.table_name)::regclass
                  AND attname=field AND attnum>0 AND NOT attisdropped
            ) THEN
                RAISE EXCEPTION 'History field %.% is missing',settings.table_name,field;
            END IF;
            parts=parts||format(', ($1).%I AS %I',field,field);
        END LOOP;
        projection=format('SELECT to_jsonb(r) FROM (SELECT %s) r',parts);
        EXECUTE format('CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OR DELETE ON public.%I '
            'FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change(%L,%L,%L)',
            settings.table_name,settings.record_kind,projection,settings.prefix);
    END LOOP;
END
$$;
