DO $$
DECLARE
    target record;
BEGIN
    FOR target IN SELECT * FROM (VALUES
        ('transport_orders','ORDER'),
        ('transport_loads','LOAD'),
        ('digital_customer_requests','PORTAL_REQUEST')
    ) AS cancellation(table_name,record_kind)
    LOOP
        EXECUTE format('ALTER TABLE public.%I
            ADD COLUMN cancellation_reason_code_id uuid,
            ADD COLUMN cancellation_reason_snapshot jsonb,
            ADD COLUMN cancellation_note varchar(4000),
            ADD FOREIGN KEY (tenant_id,branch_id,cancellation_reason_code_id)
                REFERENCES public.master_data_records(tenant_id,branch_id,id),
            ADD CHECK ((cancellation_reason_code_id IS NULL AND cancellation_reason_snapshot IS NULL)
                OR (cancellation_reason_code_id IS NOT NULL AND cancellation_reason_snapshot IS NOT NULL
                    AND jsonb_typeof(cancellation_reason_snapshot)=''object''))',target.table_name);

        EXECUTE format('CREATE TRIGGER tmsone_cancellation_history
            AFTER UPDATE OF cancellation_reason_code_id,cancellation_reason_snapshot,cancellation_note ON public.%I
            FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change(%L,%L,%L)',
            target.table_name,target.record_kind,$projection$
                SELECT to_jsonb(projected) FROM (
                    SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).id AS _record,
                           ($1).cancellation_reason_code_id AS cancellation_reason_code_id,
                           ($1).cancellation_reason_snapshot->>'code' AS cancellation_reason_code,
                           ($1).cancellation_note AS cancellation_note
                ) AS projected
            $projection$,'cancellation');
    END LOOP;
END
$$;
