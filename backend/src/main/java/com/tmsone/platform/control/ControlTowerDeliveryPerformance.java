package com.tmsone.platform.control;

import com.tmsone.platform.analytics.AnalyticsWorkbook.Heading;
import com.tmsone.platform.analytics.AnalyticsWorkbook.Sheet;
import com.tmsone.platform.control.ControlTowerTypes.Scope;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class ControlTowerDeliveryPerformance {
    private static final int PAGE_SIZE = 25;
    private static final int EXPORT_LIMIT = 100_000;
    private static final String HISTORY = """
        WITH finished AS (
            SELECT t.id,t.reference,completed.delivered_at
            """ + ControlTowerQueries.FINISHED + """
        ), milestones AS (
            SELECT f.id,f.reference,f.delivered_at AS recorded_at,final_stop.appointment_at,
                final_stop.completed_at,movement.started_at,proof.delivered_at AS proof_at,
                extract(epoch FROM ((proof.delivered_at AT TIME ZONE :timezone)
                    - (movement.started_at AT TIME ZONE :timezone))) / 3600 AS duration_hours
            FROM finished f
            LEFT JOIN LATERAL (
                SELECT s.appointment_at,s.completed_at FROM transport_stops s
                WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.trip_id=f.id AND s.type='DELIVERY'
                ORDER BY s.sequence DESC LIMIT 1
            ) final_stop ON true
            LEFT JOIN LATERAL (
                SELECT max(p.delivered_at) AS delivered_at FROM transport_pods p
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND p.trip_id=f.id
            ) proof ON true
            LEFT JOIN LATERAL (
                SELECT coalesce(
                    min(e.occurred_at) FILTER (WHERE e.event_type='DEPARTED'),
                    min(e.occurred_at) FILTER (WHERE e.event_type='DISPATCHED')
                ) AS started_at
                FROM transport_events e
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.trip_id=f.id
                    AND e.event_type IN ('DEPARTED','DISPATCHED') AND e.occurred_at<=proof.delivered_at
            ) movement ON true
        ), history AS (
            SELECT id,reference,recorded_at,appointment_at,completed_at,started_at,proof_at,
                CASE WHEN duration_hours>=0 THEN duration_hours END AS duration_hours,
                CASE WHEN completed_at<=appointment_at THEN 'ON_TIME'
                     WHEN completed_at>appointment_at THEN 'LATE'
                     ELSE 'UNRATED' END AS outcome
            FROM milestones
            UNION ALL
            SELECT e.trip_id,t.reference,max(e.occurred_at),NULL,NULL,NULL,NULL,NULL,'CANCELLED'
            FROM transport_events e
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.trip_id)
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.event_type='CANCELLED'
                AND t.status='CANCELLED'
                AND e.occurred_at>=cast(:from AS timestamp) AND e.occurred_at<(cast(:today AS date)+1)::timestamp
                AND NOT EXISTS (SELECT 1 FROM transport_events later
                    WHERE (later.tenant_id,later.branch_id,later.trip_id)=(e.tenant_id,e.branch_id,e.trip_id)
                      AND later.event_type='CANCELLED' AND later.occurred_at>=(cast(:today AS date)+1)::timestamp)
            GROUP BY e.trip_id,t.reference
        )
        """;
    private static final String TREND = HISTORY + """
        , buckets AS (
            SELECT bucket::date AS day FROM generate_series(
                cast(:from AS timestamp), cast(:today AS timestamp), cast(:step AS interval)
            ) bucket
        ), totals AS (
            SELECT date_trunc(:bucketUnit,recorded_at)::date AS day,round(avg(duration_hours),3) AS average_hours,
                count(duration_hours) AS measured,count(*) FILTER (WHERE outcome='ON_TIME') AS on_time,
                count(*) FILTER (WHERE outcome='LATE') AS late,count(*) FILTER (WHERE outcome='CANCELLED') AS cancelled,
                count(*) FILTER (WHERE outcome='UNRATED') AS unrated
            FROM history GROUP BY 1
        )
        SELECT b.day,d.average_hours,coalesce(d.measured,0) AS measured,coalesce(d.on_time,0) AS on_time,
            coalesce(d.late,0) AS late,coalesce(d.cancelled,0) AS cancelled,coalesce(d.unrated,0) AS unrated
        FROM buckets b LEFT JOIN totals d ON d.day=b.day
        ORDER BY b.day
        """;

    private static final String EVIDENCE = HISTORY + """
        SELECT id,reference,recorded_at,appointment_at,completed_at,started_at,proof_at,
            round(duration_hours,3) AS duration_hours,outcome
        FROM history
        """;
    private static final String EVIDENCE_ORDER = " ORDER BY recorded_at DESC,id DESC LIMIT :limit";

    private final NamedParameterJdbcTemplate jdbc;

    ControlTowerDeliveryPerformance(NamedParameterJdbcTemplate jdbc) {
        this.jdbc=jdbc;
    }

    Trend trend(Scope scope,String period) {
        LocalDate today=scope.today();
        LocalDate from=switch (period) {
            case "7d" -> today.minusDays(6);
            case "30d" -> today.minusDays(29);
            case "12m" -> today.withDayOfMonth(1).minusMonths(11);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose 7 days, 30 days or 12 months");
        };
        boolean monthly="12m".equals(period);
        var params=scope.sql().addValue("from",from)
            .addValue("step",monthly ? "1 month" : "1 day")
            .addValue("bucketUnit",monthly ? "month" : "day");
        List<Point> points=jdbc.query(TREND,params,(rs,index)->new Point(rs.getObject("day",LocalDate.class),
            rs.getBigDecimal("average_hours"),rs.getLong("measured"),rs.getLong("on_time"),
            rs.getLong("late"),rs.getLong("cancelled"),rs.getLong("unrated")));
        return new Trend(from,today,scope.timezone().getId(),period,points);
    }

    EvidencePage evidence(Scope scope,LocalDate from,LocalDate to,EvidenceKind kind,int page) {
        if (page < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a positive page number");
        var params=evidenceParameters(scope,from,to,kind).addValue("offset",(page-1L)*PAGE_SIZE)
            .addValue("limit",PAGE_SIZE+1);
        List<EvidenceRow> rows=jdbc.query(evidenceSql(kind)+" OFFSET :offset",params,(rs,index)->evidenceRow(rs));
        return new EvidencePage(from,to,scope.timezone().getId(),kind,page,rows.size()>PAGE_SIZE,
            rows.subList(0,Math.min(rows.size(),PAGE_SIZE)));
    }

    Sheet evidenceExport(Scope scope,LocalDate from,LocalDate to,EvidenceKind kind,String locale) {
        var params=evidenceParameters(scope,from,to,kind).addValue("limit",EXPORT_LIMIT+1);
        boolean measured=kind==EvidenceKind.MEASURED;
        var rows=jdbc.query(evidenceSql(kind),params,(rs,index)->exportRow(evidenceRow(rs),measured,locale));
        if (rows.size()>EXPORT_LIMIT) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,"Narrow the filters before exporting these trips");
        }

        var trip=heading(locale,"Trip","الرحلة","Trajet",18);
        var recorded=heading(locale,"Recorded date","التاريخ المسجّل","Date enregistrée",24);
        var headings=measured ? List.of(trip,recorded,
            heading(locale,"Departure or dispatch","المغادرة أو الإرسال","Départ ou expédition",26),
            heading(locale,"Last proof of delivery","آخر إثبات تسليم","Dernière preuve de livraison",29),
            new Heading(locale.equals("fr") ? "Heures" : "Hours","الساعات",14,"NUMBER"))
            : List.of(trip,heading(locale,"Result","النتيجة","Résultat",18),recorded,
                heading(locale,"Final appointment","الموعد الأخير","Dernier rendez-vous",24),
                heading(locale,"Final stop completed","اكتمال المحطة الأخيرة","Dernier arrêt terminé",25));
        return new Sheet(locale.equals("fr") ? "Trajets" : "Trips","الرحلات",headings,rows,true,List.of());
    }

    private static String evidenceSql(EvidenceKind kind) {
        String filter=switch (kind) {
            case ALL -> "";
            case MEASURED -> " WHERE duration_hours IS NOT NULL";
            default -> " WHERE outcome=:kind";
        };
        return EVIDENCE+filter+EVIDENCE_ORDER;
    }

    private static MapSqlParameterSource evidenceParameters(Scope scope,LocalDate from,LocalDate to,EvidenceKind kind) {
        if (from.isAfter(to) || to.isAfter(scope.today()) || from.plusYears(1).isBefore(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose an inclusive date range of up to one year");
        }
        return scope.sql().addValue("from",from).addValue("today",to).addValue("kind",kind.name());
    }

    private static EvidenceRow evidenceRow(ResultSet rs) throws SQLException {
        return new EvidenceRow(rs.getObject("id",UUID.class),rs.getString("reference"),rs.getString("outcome"),
            rs.getObject("recorded_at",LocalDateTime.class),rs.getObject("appointment_at",LocalDateTime.class),
            rs.getObject("completed_at",LocalDateTime.class),rs.getObject("started_at",LocalDateTime.class),
            rs.getObject("proof_at",LocalDateTime.class),rs.getBigDecimal("duration_hours"));
    }

    private static List<String> exportRow(EvidenceRow trip,boolean measured,String locale) {
        if (measured) {
            return List.of(trip.reference(),exportTime(trip.recordedAt()),exportTime(trip.startedAt()),
                exportTime(trip.proofAt()),trip.durationHours().toPlainString());
        }
        String outcome=switch (trip.outcome()) {
            case "ON_TIME" -> label(locale,"On time","في الموعد","À l’heure");
            case "LATE" -> label(locale,"Late","متأخرة","En retard");
            case "CANCELLED" -> label(locale,"Cancelled","ملغاة","Annulés");
            default -> label(locale,"Unrated","غير مقيّمة","Non évalués");
        };
        return List.of(trip.reference(),outcome,exportTime(trip.recordedAt()),exportTime(trip.appointmentAt()),
            exportTime(trip.completedAt()));
    }

    private static Heading heading(String locale,String en,String ar,String fr,int width) {
        return new Heading(locale.equals("fr") ? fr : en,ar,width);
    }

    private static String label(String locale,String en,String ar,String fr) {
        return switch (locale) {
            case "ar" -> ar;
            case "fr" -> fr;
            default -> en;
        };
    }

    private static String exportTime(LocalDateTime time) {
        return time==null ? "" : DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(time).replace('T',' ');
    }

    record Trend(LocalDate from,LocalDate to,String timezone,String period,List<Point> points) { }

    record Point(LocalDate date,BigDecimal averageDeliveryHours,long measuredTrips,long onTimeTrips,
                 long lateTrips,long cancelledTrips,long unratedTrips) { }

    enum EvidenceKind { ALL, MEASURED, ON_TIME, LATE, CANCELLED, UNRATED }

    record EvidencePage(LocalDate from,LocalDate to,String timezone,EvidenceKind kind,int page,boolean hasMore,
                        List<EvidenceRow> rows) { }

    record EvidenceRow(UUID id,String reference,String outcome,LocalDateTime recordedAt,LocalDateTime appointmentAt,
                       LocalDateTime completedAt,LocalDateTime startedAt,LocalDateTime proofAt,BigDecimal durationHours) { }
}
