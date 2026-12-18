ALTER TABLE document_intake
    DROP CONSTRAINT document_intake_tenant_id_branch_id_checksum_key,
    ADD CONSTRAINT document_intake_branch_checksum_kind_key UNIQUE (tenant_id, branch_id, checksum, kind);

-- Permit reclassification after rejection while keeping a single live copy of the file.
CREATE UNIQUE INDEX document_intake_active_checksum_idx
    ON document_intake (tenant_id, branch_id, checksum)
    WHERE status <> 'REJECTED';
