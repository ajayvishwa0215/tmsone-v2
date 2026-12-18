package com.tmsone.platform.digital;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DigitalAccess {
    private final TenantAccess access;
    private final JdbcTemplate jdbc;

    public DigitalAccess(TenantAccess access, JdbcTemplate jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    public Scope require(CurrentUser user, UUID tenant, UUID branch, String action, String partnerKind) {
        Scope scope = actor(user, tenant, branch);
        if (scope.internal()) {
            if (!"view".equals(action)) access.requireBranchPermission(user, tenant, branch, "digital." + action);
        } else if (partnerKind == null || !partnerKind.equals(scope.kind())) {
            throw forbidden("This workspace is outside your partner access");
        }
        return scope;
    }

    Scope actor(CurrentUser user, UUID tenant, UUID branch) {
        access.requireBranchPermission(user, tenant, branch, "digital.view");
        return jdbc.query("""
            SELECT b.timezone,t.currency,p.kind,p.subject_id,p.status,p.branch_id
            FROM branches b JOIN tenants t ON t.id=b.tenant_id
            LEFT JOIN tenant_memberships m ON m.tenant_id=b.tenant_id AND m.user_id=? AND m.status='ACTIVE'
            LEFT JOIN digital_partner_accounts p ON (p.tenant_id,p.membership_id)=(m.tenant_id,m.id)
            WHERE b.tenant_id=? AND b.id=? AND b.active
            """, rs -> {
                if (!rs.next()) throw forbidden("This branch is outside your access");
                String kind = rs.getString("kind");
                if (kind != null && (!"ACTIVE".equals(rs.getString("status")) || !branch.equals(rs.getObject("branch_id", UUID.class)))) {
                    throw forbidden("Your portal link is inactive in this branch");
                }
                return new Scope(tenant,branch,user.id(),kind == null ? "INTERNAL" : kind,
                    rs.getObject("subject_id", UUID.class),ZoneId.of(rs.getString("timezone")),rs.getString("currency").strip());
            }, user.id(),tenant,branch);
    }

    void requireManagement(CurrentUser user, UUID tenant, UUID branch) {
        access.requireIamManager(user, tenant);
        require(user,tenant,branch,"configure",null);
    }

    static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN,message);
    }

    public record Scope(UUID tenant, UUID branch, UUID actor, String kind, UUID subjectId, ZoneId timezone, String currency) {
        public boolean internal() { return "INTERNAL".equals(kind); }
    }
}
