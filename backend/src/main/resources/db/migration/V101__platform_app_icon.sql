ALTER TABLE platform_branding
    ADD COLUMN icon_version uuid,
    ADD COLUMN icon_payload bytea,
    ADD COLUMN icon_content_type varchar(24),
    ADD COLUMN icon_width integer,
    ADD COLUMN icon_height integer,
    ADD CONSTRAINT platform_branding_icon_check CHECK (
        num_nonnulls(icon_version, icon_payload, icon_content_type, icon_width, icon_height) IN (0, 5)
        AND (icon_version IS NULL OR (
            octet_length(icon_payload) BETWEEN 1 AND 524288
            AND icon_content_type IN ('image/png', 'image/jpeg', 'image/webp')
            AND icon_width BETWEEN 1 AND 4096
            AND icon_height = icon_width
        ))
    );

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tmsone_app') THEN
        GRANT UPDATE (icon_version, icon_payload, icon_content_type, icon_width, icon_height)
            ON platform_branding TO tmsone_app;
    END IF;
END
$$;
