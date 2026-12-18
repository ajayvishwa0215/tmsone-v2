ALTER TABLE platform_branding
    ADD COLUMN logo_version uuid,
    ADD COLUMN logo_payload bytea,
    ADD COLUMN logo_content_type varchar(24),
    ADD COLUMN logo_width integer,
    ADD COLUMN logo_height integer,
    ADD CONSTRAINT platform_branding_logo_check CHECK (
        num_nonnulls(logo_version, logo_payload, logo_content_type, logo_width, logo_height) IN (0, 5)
        AND (logo_version IS NULL OR (
            octet_length(logo_payload) BETWEEN 1 AND 524288
            AND logo_content_type IN ('image/png', 'image/jpeg', 'image/webp')
            AND logo_width BETWEEN 1 AND 4096
            AND logo_height BETWEEN 1 AND 4096
        ))
    );

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tmsone_app') THEN
        GRANT UPDATE (logo_version, logo_payload, logo_content_type, logo_width, logo_height)
            ON platform_branding TO tmsone_app;
    END IF;
END
$$;
