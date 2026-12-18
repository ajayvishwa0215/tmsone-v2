ALTER TABLE tenants ADD COLUMN default_branch_id uuid;

ALTER TABLE tenants ADD CONSTRAINT tenant_default_branch_fkey
    FOREIGN KEY (id, default_branch_id) REFERENCES branches (tenant_id, id)
    ON DELETE SET NULL (default_branch_id);
