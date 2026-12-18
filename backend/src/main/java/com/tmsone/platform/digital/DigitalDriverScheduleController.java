package com.tmsone.platform.digital;

import com.tmsone.platform.iam.CurrentUser;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/drivers/schedule")
class DigitalDriverScheduleController {
    private static final String SCHEDULE = """
        WITH scheduled AS (
            SELECT t.id,t.reference,t.status,t.driver_id,t.helper_id,t.cargo_description,
                v.code AS vehicle_code,v.name AS vehicle_name,stops.origin,stops.destination,
                schedule.start_at,
                CASE WHEN t.status IN ('DELIVERED','CLOSED') AND events.finished_at>schedule.start_at THEN events.finished_at
                    ELSE greatest(t.latest_eta,stops.latest_appointment,
                        schedule.start_at+make_interval(mins=>r.duration_minutes)) END AS end_at
            FROM transport_trips t
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            LEFT JOIN transport_routes r ON (r.tenant_id,r.branch_id,r.trip_id)=(t.tenant_id,t.branch_id,t.id)
            LEFT JOIN LATERAL (
                SELECT min(s.appointment_at) AS first_appointment,
                    max(s.appointment_at + make_interval(mins=>s.dwell_minutes)) AS latest_appointment,
                    (array_agg(s.location ORDER BY s.sequence))[1] AS origin,
                    (array_agg(s.location ORDER BY s.sequence DESC))[1] AS destination
                FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ) stops ON true
            LEFT JOIN LATERAL (
                SELECT min(e.occurred_at) FILTER (WHERE e.event_type IN ('DISPATCHED','DEPARTED')) AS started_at,
                    coalesce(max(e.occurred_at) FILTER (WHERE e.event_type='DELIVERED'),
                        max(e.occurred_at) FILTER (WHERE e.event_type='CLOSED')) AS finished_at
                FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
                    AND e.event_type IN ('DISPATCHED','DEPARTED','DELIVERED','CLOSED')
            ) events ON true
            CROSS JOIN LATERAL (SELECT coalesce(t.planned_dispatch_at,stops.first_appointment,events.started_at) AS start_at) schedule
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.driver_id IS NOT NULL
                AND :driver IN (t.driver_id,t.helper_id)
                AND t.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
                AND (t.planned_dispatch_at IS NULL OR t.planned_dispatch_at<:until)
        )
        SELECT id,reference,status,driver_id,helper_id,cargo_description,vehicle_code,vehicle_name,origin,destination,start_at,
            CASE WHEN end_at>start_at THEN end_at END AS end_at
        FROM scheduled
        WHERE start_at<:until AND (start_at>=:from OR end_at>:from)
        ORDER BY start_at,reference,id
        """;

    private final DigitalAccess access;
    private final DigitalDriverStore store;

    DigitalDriverScheduleController(DigitalAccess access, DigitalDriverStore store) {
        this.access=access;
        this.store=store;
    }

    @GetMapping
    Map<String,Object> schedule(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to) {
        var scope=access.require(user,tenantId,branchId,"view","DRIVER");
        if (scope.internal() || scope.subjectId()==null) throw DigitalAccess.forbidden("This schedule requires a linked driver account");
        if (from.getYear()<1900 || to.getYear()>9999 || to.isBefore(from) || to.isAfter(from.plusDays(41))) {
            throw DigitalDriverStore.invalid("Choose a schedule range of up to 42 days");
        }
        var trips=store.list(scope,SCHEDULE,null,"driver",scope.subjectId(),"from",from.atStartOfDay(),"until",to.plusDays(1).atStartOfDay());
        return Map.of("from",from,"to",to,"businessDate",DigitalDriverStore.now(scope).toLocalDate(),"timezone",scope.timezone().getId(),"trips",trips);
    }
}
