CREATE TABLE membership_branch_grants (
    tenant_id uuid NOT NULL,
    membership_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    granted_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, membership_id, branch_id),
    FOREIGN KEY (tenant_id, membership_id) REFERENCES tenant_memberships(tenant_id, id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id, branch_id) REFERENCES branches(tenant_id, id)
);

INSERT INTO membership_branch_grants (tenant_id, membership_id, branch_id)
SELECT m.tenant_id, m.id, b.id
FROM tenant_memberships m
JOIN branches b ON b.tenant_id = m.tenant_id AND b.id = m.default_branch_id
WHERE m.status <> 'REMOVED' AND b.active;

UPDATE tenant_memberships m
SET default_branch_id = NULL
WHERE m.default_branch_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM membership_branch_grants g
      WHERE g.tenant_id = m.tenant_id AND g.membership_id = m.id AND g.branch_id = m.default_branch_id
  );

ALTER TABLE tenant_memberships
    ADD CONSTRAINT membership_default_branch_grant_fkey
    FOREIGN KEY (tenant_id, id, default_branch_id)
    REFERENCES membership_branch_grants (tenant_id, membership_id, branch_id)
    DEFERRABLE INITIALLY DEFERRED;
