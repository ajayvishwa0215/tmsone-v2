package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class DigitalCarrierStore {
    static final String PROFILES = """
        SELECT c.id,c.code,c.name,c.contact_name,c.email,c.phone,c.service_regions,c.services,
            c.trade_licence,c.licence_expires_on,c.insurance_reference,c.insurance_expires_on,c.document_reference,
            c.notes,c.status,c.updated_at,
            c.payment_terms_days,array_to_string(c.equipment_capabilities,',') AS equipment_capabilities,
            c.handles_dangerous_goods,c.cross_border,c.temperature_monitoring,
            c.status='ACTIVE' AND c.licence_expires_on>=:today AND c.insurance_expires_on>=:today AS eligible
        FROM digital_carriers c WHERE c.tenant_id=:tenant AND c.branch_id=:branch
        """;
    static final String CAPACITY = """
        SELECT o.id,o.carrier_id,c.name AS carrier_name,o.origin,o.destination,o.origin_location_id,o.destination_location_id,o.equipment,
            o.available_from,o.available_until,o.units,o.payload_tonnes,o.vehicle_reference,o.notes,o.status
        FROM digital_carrier_capacity o
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.carrier_id)
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch
        """;
    static final String TRIPS = """
        SELECT t.id,t.reference,t.status,t.planned_dispatch_at,t.equipment,t.cargo_description,t.weight_tonnes,
            coalesce(p.location,first_order.pickup_location) AS origin,
            coalesce(d.location,last_order.delivery_location) AS destination,
            CASE WHEN p.location IS NULL THEN first_order.pickup_location_id ELSE p.location_id END AS origin_location_id,
            CASE WHEN d.location IS NULL THEN last_order.delivery_location_id ELSE d.location_id END AS destination_location_id
        FROM transport_trips t
        LEFT JOIN LATERAL (
            SELECT s.location,s.location_id FROM transport_stops s WHERE
                (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id) AND s.type='PICKUP'
            ORDER BY s.sequence LIMIT 1
        ) p ON true
        LEFT JOIN LATERAL (
            SELECT s.location,s.location_id FROM transport_stops s WHERE
                (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id) AND s.type='DELIVERY'
            ORDER BY s.sequence DESC LIMIT 1
        ) d ON true
        LEFT JOIN LATERAL (
            SELECT o.pickup_location,CAST(o.master_data->>'pickupLocationId' AS uuid) AS pickup_location_id FROM transport_orders o
            WHERE (o.tenant_id,o.branch_id,o.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ORDER BY o.pickup_at,o.id LIMIT 1
        ) first_order ON true
        LEFT JOIN LATERAL (
            SELECT o.delivery_location,CAST(o.master_data->>'deliveryLocationId' AS uuid) AS delivery_location_id FROM transport_orders o
            WHERE (o.tenant_id,o.branch_id,o.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ORDER BY o.delivery_at DESC NULLS LAST,o.pickup_at DESC,o.id LIMIT 1
        ) last_order ON true
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch
        """;
    static final String TENDERS = """
        SELECT n.id,n.reference,n.trip_id,t.reference AS trip_reference,t.status AS trip_status,n.origin,n.destination,
            n.origin_location_id,n.destination_location_id,
            n.cargo_summary,n.weight_tonnes,n.equipment,n.pickup_at,n.response_due_at,n.budget,n.currency,n.requirements,
            n.status, CASE WHEN n.status='OPEN' AND n.response_due_at<=:now THEN 'EXPIRED' ELSE n.status END AS display_status,
            n.created_at
        FROM digital_carrier_tenders n
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(n.tenant_id,n.branch_id,n.trip_id)
        WHERE n.tenant_id=:tenant AND n.branch_id=:branch
        """;
    private static final String INVITED_ONLY = """
        AND n.status<>'DRAFT' AND EXISTS (
            SELECT 1 FROM digital_tender_invitations i
            WHERE (i.tenant_id,i.branch_id,i.tender_id)=(n.tenant_id,n.branch_id,n.id) AND i.carrier_id=:subject
        )
        AND NOT EXISTS (
            SELECT 1 FROM transport_carrier_recoveries c
            JOIN digital_carrier_awards a ON (a.tenant_id,a.branch_id,a.id)=(c.tenant_id,c.branch_id,c.award_id)
            WHERE (a.tenant_id,a.branch_id,a.tender_id)=(n.tenant_id,n.branch_id,n.id) AND c.status='APPROVED'
        )
        """;
    private static final String LOCATIONS = """
        SELECT m.id,m.code,m.name,m.name_ar FROM master_data_records m
        WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.kind='LOCATION' AND m.active
        """;
    private static final String PARTNER_LOCATIONS = """
        AND (EXISTS (
            SELECT 1 FROM digital_carrier_capacity o WHERE o.tenant_id=:tenant AND o.branch_id=:branch
                AND o.carrier_id=:subject AND m.id IN (o.origin_location_id,o.destination_location_id)
        ) OR EXISTS (
            SELECT 1 FROM digital_carrier_tenders n WHERE n.tenant_id=:tenant AND n.branch_id=:branch
                AND m.id IN (n.origin_location_id,n.destination_location_id)
        """ + INVITED_ONLY + "))";
    static final String RESPONSES = """
        SELECT r.id,r.carrier_id,c.name AS carrier_name,r.revision,r.decision,r.quoted_rate,r.capacity_id,
            r.vehicle_reference,r.availability,r.revised_pickup_at,r.notes,r.submitted_at,
            r.revision=max(r.revision) OVER (PARTITION BY r.carrier_id) AS current
        FROM digital_tender_responses r
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.carrier_id)
        WHERE r.tenant_id=:tenant AND r.branch_id=:branch AND r.tender_id=:id
        """;
    static final String AWARDS = """
        SELECT a.id,a.carrier_id,c.name AS carrier_name,a.response_id,a.amount,a.currency,a.pickup_at,a.vehicle_reference,
            a.notes,a.status,a.awarded_at,a.revoked_at,a.revocation_reason
        FROM digital_carrier_awards a
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
        WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.tender_id=:id
        """;
    private static final String CARRIER_SETTLEMENTS = """
        SELECT s.id,s.reference,s.carrier_id,c.name AS carrier_name,s.trip_id,t.reference AS trip_reference,
            s.service_on,s.status,s.net_amount,s.currency,s.source_reference,s.settled_at
        FROM commercial_settlements s
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(s.tenant_id,s.branch_id,s.carrier_id)
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
        WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.payee_type='CARRIER'
            AND s.status IN ('APPROVED','SETTLED')
        """;
    private static final Set<String> LOCAL_TIME_FIELDS = Set.of("available_from","available_until","pickup_at",
        "response_due_at","revised_pickup_at","planned_dispatch_at");
    private final NamedParameterJdbcTemplate db;

    DigitalCarrierStore(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    Map<String,Object> dashboard(Scope scope) {
        if (!scope.internal()) profile(scope,scope.subjectId());
        return Map.of("currency",scope.currency(),"timezone",scope.timezone().getId(),"businessDate",today(scope),
            "carriers",rows(scope,PROFILES + visibility(scope,"c.id") + " ORDER BY c.name LIMIT 500"),
            "locations",rows(scope,locationChoices(scope) + " ORDER BY m.name,m.code"),
            "capacity",rows(scope,CAPACITY + visibility(scope,"o.carrier_id") + " ORDER BY o.available_from DESC LIMIT 500"),
            "tenders",rows(scope,TENDERS + (scope.internal() ? "" : INVITED_ONLY) + " ORDER BY n.created_at DESC LIMIT 500"),
            "trips",scope.internal() ? rows(scope,TRIPS + """
                AND t.status='PLANNED' AND NOT EXISTS(
                    SELECT 1 FROM digital_carrier_tenders n WHERE
                        (n.tenant_id,n.branch_id,n.trip_id)=(t.tenant_id,t.branch_id,t.id)
                        AND n.status IN ('DRAFT','OPEN','AWARDED')
                )
                ORDER BY t.planned_dispatch_at,t.reference LIMIT 300
                """) : List.of(),
            "settlements",rows(scope,CARRIER_SETTLEMENTS+visibility(scope,"s.carrier_id")+" ORDER BY s.service_on DESC,s.reference LIMIT 300"));
    }

    Map<String,Object> capacityLocation(Scope scope, UUID id) {
        return rows(scope,locationChoices(scope) + " AND m.id=:id","id",id).stream().findFirst()
            .orElseThrow(()->invalid("Select an active location available to this carrier"));
    }

    private static String locationChoices(Scope scope) {
        return LOCATIONS + (scope.internal() ? "" : PARTNER_LOCATIONS);
    }

    Map<String,Object> profile(Scope scope, UUID id) {
        return one(scope,PROFILES+visibility(scope,"c.id")+" AND c.id=:id","Carrier","id",id);
    }

    Map<String,Object> capacity(Scope scope, UUID id) {
        return one(scope,CAPACITY+visibility(scope,"o.carrier_id")+" AND o.id=:id","Capacity offer","id",id);
    }

    Map<String,Object> tender(Scope scope, UUID id) {
        return one(scope,TENDERS+(scope.internal() ? "" : INVITED_ONLY)+" AND n.id=:id","Tender","id",id);
    }

    Map<String,Object> detail(Scope scope, UUID id) {
        return Map.of("tender",tender(scope,id),"invitations",rows(scope,"""
            SELECT i.carrier_id,c.name AS carrier_name,c.code AS carrier_code,i.invited_at,i.note
            FROM digital_tender_invitations i
            JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(i.tenant_id,i.branch_id,i.carrier_id)
            WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.tender_id=:id
            """ + visibility(scope,"i.carrier_id")+" ORDER BY c.name","id",id),
            "responses",rows(scope,RESPONSES+visibility(scope,"r.carrier_id")+" ORDER BY r.submitted_at DESC,r.id","id",id),
            "awards",rows(scope,AWARDS+visibility(scope,"a.carrier_id")+" ORDER BY a.awarded_at DESC","id",id),
            "activity",rows(scope,"""
            SELECT e.id,e.action,e.note,e.occurred_at,c.name AS carrier_name
            FROM digital_tender_activity e
            LEFT JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(e.tenant_id,e.branch_id,e.carrier_id)
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.tender_id=:id
            """ + visibility(scope,"e.carrier_id")+" ORDER BY e.occurred_at DESC,e.id LIMIT 200","id",id));
    }

    void lock(Scope scope) {
        one(scope,"SELECT id FROM branches WHERE tenant_id=:tenant AND id=:branch AND active FOR UPDATE","Branch");
    }

    void activity(Scope scope, UUID tender, UUID carrier, String action, String note) {
        update(scope,"""
            INSERT INTO digital_tender_activity(tenant_id,branch_id,tender_id,carrier_id,actor_id,action,note)
            VALUES(:tenant,:branch,:id,:carrier,:actor,:action,:note)
            ""","id",tender,"carrier",carrier,"action",action,"note",clean(note));
    }

    List<Map<String,Object>> rows(Scope scope, String sql, Object... pairs) {
        return db.queryForList(sql,params(scope,pairs)).stream().map(DigitalCarrierStore::camelRow).toList();
    }

    Map<String,Object> one(Scope scope, String sql, String entity, Object... pairs) {
        return rows(scope,sql,pairs).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,entity+" not found in this workspace"));
    }

    UUID insert(Scope scope, String sql, Object... pairs) {
        return db.queryForObject(sql,params(scope,pairs),UUID.class);
    }

    int update(Scope scope, String sql, Object... pairs) {
        return db.update(sql,params(scope,pairs));
    }

    private static String visibility(Scope scope, String column) {
        return scope.internal() ? "" : " AND "+column+"=:subject";
    }

    private static MapSqlParameterSource params(Scope scope, Object... pairs) {
        var parameters = new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch())
            .addValue("subject",scope.subjectId()).addValue("actor",scope.actor()).addValue("now",now(scope))
            .addValue("today",today(scope));
        for (int i=0; i<pairs.length; i+=2) parameters.addValue((String)pairs[i],pairs[i+1]);
        return parameters;
    }

    private static Map<String,Object> camelRow(Map<String,Object> row) {
        var output = new LinkedHashMap<String,Object>();
        row.forEach((key,value) -> {
            String[] parts=key.split("_");
            StringBuilder name=new StringBuilder(parts[0]);
            for (int i=1; i<parts.length; i++) name.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
            if (value instanceof Date date) value=date.toLocalDate();
            else if ("equipment_capabilities".equals(key)) {
                String codes=(String)value;
                value=codes==null||codes.isEmpty()?List.of():List.of(codes.split(","));
            }
            else if (value instanceof Timestamp at) {
                if (LOCAL_TIME_FIELDS.contains(key)) value=at.toLocalDateTime();
                else value=at.toInstant();
            }
            output.put(name.toString(),value);
        });
        return output;
    }

    static LocalDateTime now(Scope scope) { return LocalDateTime.now(scope.timezone()).withNano(0); }
    static LocalDate today(Scope scope) { return LocalDate.now(scope.timezone()); }
    static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
}
