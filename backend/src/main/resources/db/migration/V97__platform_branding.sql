CREATE TABLE platform_branding (
    singleton boolean PRIMARY KEY CHECK (singleton),
    copyright_text varchar(160) NOT NULL
);

INSERT INTO platform_branding (singleton, copyright_text) VALUES (true, '© Information Dynamics');

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tmsone_app') THEN
        REVOKE ALL ON platform_branding FROM tmsone_app;
        GRANT SELECT, UPDATE (copyright_text) ON platform_branding TO tmsone_app;
    END IF;
END
$$;
