CREATE TABLE fleet_driver_calendar_periods (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    kind varchar(16) NOT NULL CHECK (kind IN ('AVAILABLE','UNAVAILABLE','LEAVE')),
    starts_at timestamp NOT NULL,
    ends_at timestamp NOT NULL,
    notes varchar(2000),
    version integer NOT NULL DEFAULT 1 CHECK (version > 0),
    active boolean NOT NULL DEFAULT true,
    CHECK (ends_at > starts_at AND ends_at <= starts_at + interval '366 days'),
    FOREIGN KEY (tenant_id, branch_id, driver_id) REFERENCES transport_resources (tenant_id, branch_id, id)
);

CREATE INDEX fleet_driver_calendar_active_idx
    ON fleet_driver_calendar_periods(tenant_id, branch_id, starts_at, ends_at) WHERE active;

SELECT tmsone_apply_branch_policies();

CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE OF driver_id,kind,starts_at,ends_at,notes,active
    ON fleet_driver_calendar_periods
FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('RESOURCE', $query$
    SELECT jsonb_build_object('_tenant',($1).tenant_id,'_branch',($1).branch_id,'_record',($1).driver_id,
        '_kind','DRIVER','id',($1).id,'kind',($1).kind,'start',($1).starts_at,'end',($1).ends_at,
        'notes',($1).notes,'active',($1).active)
$query$, 'availability');
