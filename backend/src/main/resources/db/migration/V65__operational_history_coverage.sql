DO $$
DECLARE
    capture record;
    field text;
    parts text;
    projection text;
    trigger_kind text;
BEGIN
    FOR capture IN SELECT * FROM (VALUES
        ('document_intake','INTAKE_','kind status version filename media_type page_count related_id result_id result_reference rejection_reason'),
        ('operations_agent_proposals','AGENT_','kind source_id status requested_at expires_at decided_at decision_note'),
        ('digital_customer_threads','PORTAL_THREAD','reference customer_id request_id order_id status'),
        ('digital_driver_incidents','DRIVER_INCIDENT','trip_id driver_id incident_type severity occurred_at status resolved_at'),
        ('digital_driver_expenses','DRIVER_EXPENSE','trip_id driver_id vehicle_id category incurred_on amount reference status reviewed_at'),
        ('digital_outbox','OUTBOX_EVENT','event_key entity_type entity_id schema_version status created_at published_at'),
        ('fleet_cost_entries','FLEET_COST','vehicle_id trip_id category incurred_on amount source_type source_id reference'),
        ('fleet_odometer_readings','FLEET_ODOMETER','vehicle_id measured_at kilometres source reference notes'),
        ('analytics_saved_views','REPORT_VIEW','name'),
        ('analytics_report_schedules','REPORT_SCHEDULE','name cadence weekday run_time lookback_days timezone recipient active next_run_at last_run_at'),
        ('analytics_report_runs','REPORT_RUN','source schedule_id scheduled_for status delivery_status row_count truncated finished_at')
    ) AS entries(table_name,record_kind,fields)
    LOOP
        trigger_kind=capture.record_kind;
        parts='($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).id AS _record';
        IF capture.record_kind IN ('INTAKE_','AGENT_') THEN
            trigger_kind='RESOURCE';
            parts=parts||format(', %L||($1).kind AS _kind',capture.record_kind);
        END IF;
        IF capture.record_kind IN ('REPORT_VIEW','REPORT_SCHEDULE') THEN
            parts=parts||', (($1).definition->>''source'') AS report_source, (($1).definition->''columns'') AS report_columns';
        END IF;
        FOREACH field IN ARRAY string_to_array(capture.fields,' ')
        LOOP
            IF NOT EXISTS (
                SELECT 1 FROM pg_attribute
                WHERE attrelid=format('public.%I',capture.table_name)::regclass
                  AND attname=field AND attnum>0 AND NOT attisdropped
            ) THEN
                RAISE EXCEPTION 'History field %.% is missing',capture.table_name,field;
            END IF;
            parts=parts||format(', ($1).%I AS %I',field,field);
        END LOOP;
        projection=format('SELECT to_jsonb(r) FROM (SELECT %s) r',parts);
        EXECUTE format('CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OR DELETE ON public.%I '
            'FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change(%L,%L,%L)',
            capture.table_name,trigger_kind,projection,'');
    END LOOP;
END
$$;
