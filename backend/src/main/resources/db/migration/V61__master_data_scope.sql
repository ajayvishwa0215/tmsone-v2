-- The automatic operational policy installer does not include master_data_* tables.
ALTER TABLE master_data_records ENABLE ROW LEVEL SECURITY;

CREATE POLICY tmsone_branch_scope ON master_data_records
    USING (
        tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
    )
    WITH CHECK (
        tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND branch_id = nullif(current_setting('tmsone.branch_id', true), '')::uuid
    );
