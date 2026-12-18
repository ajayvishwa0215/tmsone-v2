CREATE TABLE platform_smtp_settings (
    singleton boolean PRIMARY KEY CHECK (singleton),
    host varchar(253),
    port integer CHECK (port BETWEEN 1 AND 65535),
    from_address varchar(254),
    security varchar(8) CHECK (security IN ('STARTTLS', 'TLS', 'NONE')),
    username varchar(254),
    password_cipher bytea,
    revision integer NOT NULL DEFAULT 0 CHECK (revision >= 0),
    CHECK (num_nonnulls(host, port, from_address, security, username) IN (0, 5)),
    CHECK (password_cipher IS NULL OR (host IS NOT NULL AND octet_length(password_cipher) BETWEEN 29 AND 2080)),
    CHECK (host IS NULL OR (username = '' AND password_cipher IS NULL)
        OR (username <> '' AND password_cipher IS NOT NULL AND security <> 'NONE'))
);

INSERT INTO platform_smtp_settings (singleton) VALUES (true);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tmsone_app') THEN
        REVOKE ALL ON platform_smtp_settings FROM tmsone_app;
        GRANT SELECT, UPDATE (host, port, from_address, security, username, password_cipher, revision)
            ON platform_smtp_settings TO tmsone_app;
    END IF;
END
$$;
