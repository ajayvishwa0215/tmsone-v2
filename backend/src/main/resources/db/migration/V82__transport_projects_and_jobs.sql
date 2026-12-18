CREATE TABLE transport_projects (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    reference varchar(32) NOT NULL,
    name varchar(180) NOT NULL,
    project_type varchar(15) NOT NULL CHECK (project_type IN ('STANDARD','CONTRACTUAL','ADHOC')),
    customer_id uuid NOT NULL,
    contract_id uuid,
    quotation_reference varchar(120),
    status varchar(16) NOT NULL CHECK (status IN ('SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED')),
    booking_date date NOT NULL,
    start_date date NOT NULL,
    end_date date CHECK (end_date >= start_date),
    quantity numeric(17,3) NOT NULL CHECK (quantity >= 0),
    unit varchar(40) NOT NULL,
    weight_tonnes numeric(17,3) CHECK (weight_tonnes >= 0),
    container_required boolean NOT NULL DEFAULT false,
    details jsonb NOT NULL CHECK (jsonb_typeof(details) = 'object'),
    version integer NOT NULL DEFAULT 1,
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    FOREIGN KEY (tenant_id,branch_id,customer_id) REFERENCES transport_customers(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,contract_id) REFERENCES commercial_contracts(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,reference)
);
CREATE INDEX transport_projects_status_idx ON transport_projects(tenant_id,branch_id,status,booking_date DESC);

CREATE TABLE transport_project_containers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    project_id uuid NOT NULL,
    container_master_id uuid,
    container_number varchar(60) NOT NULL,
    seal_number varchar(80) NOT NULL,
    size_ft integer NOT NULL CHECK (size_ft BETWEEN 20 AND 45),
    container_type varchar(80),
    commodity varchar(180),
    active boolean NOT NULL DEFAULT true,
    FOREIGN KEY (tenant_id,branch_id,project_id) REFERENCES transport_projects(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,container_master_id) REFERENCES master_data_records(tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,project_id,id)
);
CREATE UNIQUE INDEX transport_project_container_number_idx
    ON transport_project_containers(tenant_id,branch_id,project_id,upper(container_number)) WHERE active;

CREATE TABLE transport_project_jobs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    project_id uuid NOT NULL,
    reference varchar(32) NOT NULL,
    delivery_order_reference varchar(120),
    status varchar(16) NOT NULL CHECK (status IN ('SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED')),
    container_id uuid,
    order_id uuid,
    trip_id uuid,
    start_at timestamp NOT NULL,
    end_at timestamp CHECK (end_at >= start_at),
    execution_mode varchar(10) NOT NULL CHECK (execution_mode IN ('INTERNAL','EXTERNAL')),
    details jsonb NOT NULL CHECK (jsonb_typeof(details) = 'object'),
    totals jsonb NOT NULL CHECK (jsonb_typeof(totals) = 'object'),
    version integer NOT NULL DEFAULT 1,
    created_by uuid NOT NULL REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id,branch_id,project_id) REFERENCES transport_projects(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,project_id,container_id)
        REFERENCES transport_project_containers(tenant_id,branch_id,project_id,id),
    FOREIGN KEY (tenant_id,branch_id,order_id) REFERENCES transport_orders(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    CHECK (trip_id IS NULL OR order_id IS NOT NULL),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,reference)
);
CREATE INDEX transport_project_jobs_scope_idx
    ON transport_project_jobs(tenant_id,branch_id,project_id,start_at DESC);
CREATE UNIQUE INDEX transport_project_jobs_order_idx
    ON transport_project_jobs(tenant_id,branch_id,order_id) WHERE order_id IS NOT NULL AND status <> 'CANCELLED';
CREATE UNIQUE INDEX transport_project_jobs_container_idx
    ON transport_project_jobs(tenant_id,branch_id,container_id) WHERE container_id IS NOT NULL AND status <> 'CANCELLED';

INSERT INTO number_series_catalog(code,name,name_ar,prefix,padding,start_value,display_order) VALUES
    ('PROJECT','Transport project','مشروع النقل','PRJ-',5,1,101),
    ('TRANSPORT_JOB','Transport job','مهمة النقل','JOB-',5,1,102);
CREATE TRIGGER assign_document_reference BEFORE INSERT ON transport_projects
    FOR EACH ROW EXECUTE FUNCTION tmsone_assign_number('PROJECT','reference');
CREATE TRIGGER assign_document_reference BEFORE INSERT ON transport_project_jobs
    FOR EACH ROW EXECUTE FUNCTION tmsone_assign_number('TRANSPORT_JOB','reference');

CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE ON transport_projects
    FOR EACH ROW EXECUTE FUNCTION tmsone_record_change('PROJECT',$projection$
        SELECT to_jsonb(record) FROM (
            SELECT ($1).tenant_id AS _tenant,($1).branch_id AS _branch,($1).id AS _record,
                ($1).reference,($1).name,($1).status,($1).project_type,($1).customer_id,($1).contract_id,
                ($1).quotation_reference,($1).booking_date,($1).start_date,($1).end_date,($1).quantity,
                ($1).unit,($1).weight_tonnes,($1).container_required,($1).details
        ) AS record
    $projection$,'');

CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE ON transport_project_jobs
    FOR EACH ROW EXECUTE FUNCTION tmsone_record_change('PROJECT_JOB',$projection$
        SELECT to_jsonb(record) FROM (
            SELECT ($1).tenant_id AS _tenant,($1).branch_id AS _branch,($1).id AS _record,
                ($1).reference,($1).status,($1).delivery_order_reference,($1).container_id,($1).order_id,($1).trip_id,
                ($1).start_at,($1).end_at,($1).execution_mode,($1).details,($1).totals
        ) AS record
    $projection$,'');

CREATE TRIGGER tmsone_record_history AFTER INSERT OR UPDATE ON transport_project_containers
    FOR EACH ROW EXECUTE FUNCTION tmsone_record_change('PROJECT',$projection$
        SELECT to_jsonb(record) FROM (
            SELECT ($1).tenant_id AS _tenant,($1).branch_id AS _branch,($1).project_id AS _record,
                ($1).container_number,($1).container_master_id,($1).seal_number,($1).size_ft,
                ($1).container_type,($1).commodity,($1).active
        ) AS record
    $projection$,'container');

SELECT tmsone_apply_branch_policies();
