SELECT tmsone_apply_branch_policies();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='tmsone_app') THEN
        REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON flyway_schema_history FROM tmsone_app;
        GRANT SELECT ON flyway_schema_history TO tmsone_app;
    END IF;
END;
$$;
