ALTER TABLE transport_customers
    DROP CONSTRAINT transport_customers_trn_check,
    ALTER COLUMN trn TYPE varchar(40),
    ADD CONSTRAINT transport_customers_trn_check CHECK (trn ~ '^[A-Za-z0-9][A-Za-z0-9 -]{0,39}$');
