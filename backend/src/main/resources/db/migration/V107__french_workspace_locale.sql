ALTER TABLE tenants
    DROP CONSTRAINT tenants_default_locale_check,
    ADD CONSTRAINT tenants_default_locale_check CHECK (default_locale IN ('en','ar','fr'));
