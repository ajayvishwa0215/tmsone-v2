package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.iam.CurrentUser;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/drivers/notifications")
class DriverAssignmentNotifications {
    private static final String CURRENT_ASSIGNMENTS = """
        FROM digital_driver_assignment_notifications n
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(n.tenant_id,n.branch_id,n.trip_id)
        WHERE n.tenant_id=:tenant AND n.branch_id=:branch AND n.driver_id=:driver
          AND t.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
          AND t.driver_id IS NOT NULL
          AND CASE n.assignment_role WHEN 'PRIMARY' THEN t.driver_id ELSE t.helper_id END = :driver
        """;
    private final DigitalAccess access;
    private final NamedParameterJdbcTemplate jdbc;

    DriverAssignmentNotifications(DigitalAccess access,NamedParameterJdbcTemplate jdbc) {
        this.access=access;
        this.jdbc=jdbc;
    }

    @GetMapping
    Inbox inbox(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId) {
        var scope = driver(user,tenantId,branchId);
        var rows = jdbc.query("""
            WITH current_notifications AS (
                SELECT n.id,t.id AS trip_id,t.reference,n.kind,n.assignment_role,n.planned_dispatch_at,n.created_at
            """ + CURRENT_ASSIGNMENTS + """
            )
            SELECT n.id,n.trip_id,n.reference,n.kind,n.assignment_role,n.planned_dispatch_at,
                n.created_at AT TIME ZONE :zone AS local_created_at,
                r.read_at IS NOT NULL AS is_read,
                count(*) FILTER (WHERE r.read_at IS NULL) OVER () AS unread_count
            FROM current_notifications n
            LEFT JOIN digital_driver_assignment_reads r
                ON (r.tenant_id,r.branch_id,r.notification_id,r.user_id)=(:tenant,:branch,n.id,:user)
            ORDER BY is_read,n.created_at DESC,n.id DESC LIMIT 100
            """, params(scope), (rs,index) -> new InboxRow(new Notification(
                rs.getObject("id",UUID.class),rs.getObject("trip_id",UUID.class),rs.getString("reference"),
                rs.getString("kind"),rs.getString("assignment_role"),rs.getObject("planned_dispatch_at",LocalDateTime.class),
                rs.getObject("local_created_at",LocalDateTime.class),rs.getBoolean("is_read")),rs.getLong("unread_count")));
        return new Inbox(rows.isEmpty() ? 0 : rows.getFirst().unread(),rows.stream().map(InboxRow::notification).toList());
    }

    @PutMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                  @PathVariable UUID id) {
        var scope = driver(user,tenantId,branchId);
        var requested = jdbc.queryForObject("""
            WITH target AS (
                SELECT n.id,n.tenant_id,n.branch_id
            """ + CURRENT_ASSIGNMENTS + """
                  AND n.id=:id
            ), recorded AS (
                INSERT INTO digital_driver_assignment_reads(tenant_id,branch_id,notification_id,user_id)
                SELECT tenant_id,branch_id,id,:user FROM target
                ON CONFLICT DO NOTHING
            )
            SELECT EXISTS (SELECT 1 FROM target)
            """, params(scope).addValue("id",id),Boolean.class);
        if (!Boolean.TRUE.equals(requested)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Assignment notification not found");
        }
    }

    private Scope driver(CurrentUser user,UUID tenantId,UUID branchId) {
        var scope = access.require(user,tenantId,branchId,"view","DRIVER");
        if (!"DRIVER".equals(scope.kind()) || scope.subjectId()==null) {
            throw DigitalAccess.forbidden("Assignment notifications are available to the assigned driver");
        }
        return scope;
    }

    private static MapSqlParameterSource params(Scope scope) {
        return new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch())
            .addValue("driver",scope.subjectId()).addValue("user",scope.actor()).addValue("zone",scope.timezone().getId());
    }

    public record Inbox(long unreadCount,List<Notification> notifications) {}
    public record Notification(UUID id,UUID tripId,String reference,String kind,String assignmentRole,
                               LocalDateTime plannedDispatchAt,LocalDateTime createdAt,boolean read) {}
    private record InboxRow(Notification notification,long unread) {}
}
