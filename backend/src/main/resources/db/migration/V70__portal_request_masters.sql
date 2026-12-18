ALTER TABLE digital_customer_requests
    ADD COLUMN master_data jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(master_data)='object'),
    ADD COLUMN master_snapshot jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(master_snapshot)='object');
