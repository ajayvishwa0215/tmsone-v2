package com.tmsone.platform.iam;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class TenantRoleTemplates {
    private final JdbcTemplate jdbc;

    public TenantRoleTemplates(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void seed(UUID tenantId) {
        jdbc.query(
            "SELECT seed_tenant_role_templates(?)",
            rs -> { return null; },
            tenantId
        );
    }
}
