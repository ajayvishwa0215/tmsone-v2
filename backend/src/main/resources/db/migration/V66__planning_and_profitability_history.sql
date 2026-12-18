CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OR DELETE ON public.transport_schedule_proposals
    FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('SCHEDULE_PROPOSAL',
        'SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).id AS _record,
            ($1).inputs->>''mode'' AS capacity_mode, ($1).inputs->''durationMinutes'' AS duration_minutes,
            jsonb_array_length(($1).inputs->''orderIds'') AS order_count, ($1).expires_at AS expires_at,
            CASE WHEN ($1).applied_at IS NULL THEN ''DRAFT'' ELSE ''APPLIED'' END AS status,
            ($1).applied_at AS applied_at) r', '');

CREATE TRIGGER tmsone_record_history AFTER INSERT ON public.commercial_profitability_periods
    FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('PROFITABILITY_PERIOD',
        'SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant, ($1).branch_id AS _branch, ($1).id AS _record,
            ($1).start_on AS start_on, ($1).end_on AS end_on, ($1).currency AS currency,
            ($1).signed_at AS signed_at, ($1).note AS note) r', 'signoff');
