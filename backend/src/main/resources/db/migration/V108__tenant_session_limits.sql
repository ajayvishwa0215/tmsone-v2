ALTER TABLE tenants
    ADD COLUMN concurrent_user_limit integer CHECK (concurrent_user_limit > 0);
