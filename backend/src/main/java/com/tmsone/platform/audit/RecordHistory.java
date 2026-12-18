package com.tmsone.platform.audit;

import com.tmsone.platform.iam.CurrentUser;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class RecordHistory {
    private static final int PAGE_SIZE=25;
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    RecordHistory(JdbcTemplate jdbc) {
        this.jdbc=jdbc;
        this.named=new NamedParameterJdbcTemplate(jdbc);
    }

    private static final Map<String,Kind> KINDS=Map.ofEntries(
        type("MASTER","settings.view","master_data_record"),
        type("CUSTOMER","settings.view","transport_customer"),
        type("VEHICLE","fleet.view","transport_resource","resource"),
        type("TRAILER","fleet.view","transport_resource","resource"),
        type("DRIVER","fleet.view","transport_resource","resource"),
        type("ORDER","transport.view","transport_order"),
        type("LOAD","transport.view","transport_load"),
        type("TRIP","transport.view","transport_trip"),
        type("PROJECT","transport.view","transport_project"),
        type("PROJECT_JOB","transport.view","transport_project_job"),
        type("SCHEDULE_PROPOSAL","transport.view","transport_schedule_proposal"),
        type("POD","transport.view","transport_pod"),
        type("PARTIAL_POD","transport.view","transport_partial_delivery"),
        type("RATE","finance.view","commercial_rate_version"),
        type("CONTRACT","finance.view","commercial_contract"),
        type("INVOICE","finance.view","commercial_invoice"),
        type("SETTLEMENT","finance.view","commercial_settlement"),
        type("COST","finance.view","commercial_cost_actual","commercial_actual_cost"),
        type("COST_POLICY","finance.view","commercial_cost_rule"),
        type("PROFITABILITY_PERIOD","finance.view","commercial_profitability_period"),
        type("ACCOUNTING_MAPPING","finance.view","commercial_accounting_mapping"),
        type("COMPLIANCE","fleet.view","compliance"),
        type("WORKSHOP_JOB","fleet_care.view","fleet_work_order"),
        type("WORKSHOP_SCHEDULE","fleet_care.view","fleet_service_schedule"),
        type("SPARE_PART","fleet_care.view","fleet_spare_part"),
        type("PURCHASE_REQUEST","fleet_care.view","fleet_parts_purchase_request"),
        type("STOCK_MOVEMENT","fleet_care.view","fleet_stock_movement"),
        type("TYRE","fleet_care.view","fleet_tyre","tyre"),
        type("FUEL_FILL","fleet_care.view","fleet_fuel_fill"),
        type("FUEL_IMPORT","fleet_care.view","fleet_fuel_import"),
        type("CARRIER","digital.view","carrier","digital_carrier"),
        type("TENDER","digital.view","carrier_tender","digital_carrier_tender"),
        type("DOCUMENT","digital.view","document","digital_document"),
        type("TEMPLATE","digital.configure","document_template"),
        type("PORTAL_REQUEST","digital.view","customer_request","digital_customer_request"),
        type("PORTAL_THREAD","digital.view","digital_customer_thread"),
        type("DRIVER_INCIDENT","digital.view","driver_incident"),
        type("DRIVER_EXPENSE","digital.view","driver_expense"),
        type("PARTNER","digital.configure","partner_account","digital_partner_account"),
        type("CONNECTOR","integrations.view","integration_connector"),
        type("INTEGRATION_DELIVERY","integrations.view","integration_delivery"),
        type("SETTINGS","settings.view","operating_settings"),
        type("MAP_SETTINGS","integrations.view","integration_map_settings"),
        type("COMPLIANCE_RULES","fleet.view","fleet_compliance_rules","branch"),
        type("DISPATCH_POLICY","settings.view","transport_dispatch_policy"),
        type("INTAKE_ORDER","transport.view","document_intake"),
        type("INTAKE_DELIVERY_NOTE","transport.view","document_intake"),
        type("INTAKE_CARRIER_INVOICE","finance.view","document_intake"),
        type("AGENT_TRIP_DRAFT","transport.view","operations_agent_proposal"),
        type("AGENT_DRIVER_MESSAGE","digital.view","operations_agent_proposal"),
        type("AGENT_POD_FOLLOW_UP","digital.view","operations_agent_proposal"),
        type("AGENT_INVOICE_DRAFT","finance.view","operations_agent_proposal"),
        type("OUTBOX_EVENT","integrations.view","digital_outbox"),
        type("FLEET_COST","fleet.view","fleet_cost_entry"),
        type("FLEET_ODOMETER","fleet_care.view","fleet_odometer_reading"),
        type("REPORT_VIEW","analytics.view","analytics_saved_view"),
        type("REPORT_SCHEDULE","analytics.view","analytics_report_schedule"),
        type("REPORT_RUN","analytics.view","analytics_report_run")
    );

    static Kind kind(String key) {
        Kind result=KINDS.get(key);
        if (result==null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Record type has no history view");
        return result;
    }

    static String uniqueLegacyKind(String entityType) {
        var matching=KINDS.entrySet().stream()
            .filter(entry->entry.getValue().legacyTypes().contains(entityType))
            .map(Map.Entry::getKey).limit(2).toList();
        return matching.size()==1 ? matching.getFirst() : null;
    }

    void requireInternal(CurrentUser user,UUID tenant,UUID branch) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
               SELECT 1 FROM tenant_memberships m JOIN digital_partner_accounts p ON
                  (p.tenant_id,p.membership_id)=(m.tenant_id,m.id)
               WHERE m.tenant_id=? AND m.user_id=? AND p.branch_id=?
            )
            """,Boolean.class,tenant,user.id(),branch))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Record history is available to internal users");
        }
    }

    boolean linkedToInvoice(UUID tenant,UUID branch,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM digital_documents WHERE tenant_id=? AND branch_id=? AND id=? AND link_type='INVOICE')
            OR EXISTS (
                SELECT 1 FROM record_history h CROSS JOIN LATERAL jsonb_array_elements(h.changes) fields
                WHERE h.tenant_id=? AND h.branch_id=? AND h.record_kind='DOCUMENT' AND h.record_id=?
                  AND fields->>'field'='link_type' AND 'INVOICE' IN (fields->>'before',fields->>'after')
            )
            """,Boolean.class,tenant,branch,id,tenant,branch,id));
    }

    void requireScheduleOwner(CurrentUser user,UUID tenant,UUID branch,UUID id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM transport_schedule_proposals
                WHERE tenant_id=? AND branch_id=? AND id=? AND created_by=?)
            """,Boolean.class,tenant,branch,id,user.id()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Schedule proposal not found");
        }
    }

    Page read(UUID tenant,UUID branch,String kind,UUID id,Kind record,String token) {
        Cursor cursor=cursor(token);
        var parameters=new MapSqlParameterSource()
            .addValue("tenant",tenant).addValue("branch",branch).addValue("kind",kind).addValue("id",id)
            .addValue("idText",id.toString()).addValue("branchText",branch.toString())
            .addValue("legacyTypes",record.legacyTypes()).addValue("limit",PAGE_SIZE+1)
            .addValue("beforeAt",cursor==null?null:cursor.time()).addValue("beforeId",cursor==null?null:cursor.id());
        var entries=named.query("""
            SELECT * FROM (
                SELECT h.id,h.action,h.occurred_at,h.actor_user_id,h.actor_name,'CHANGE' AS source,
                       h.changes::text,h.browser,h.platform
                FROM record_history h
                WHERE h.tenant_id=:tenant AND h.branch_id=:branch AND h.record_id=:id
                  AND CASE :kind
                    WHEN 'MAP_SETTINGS' THEN h.record_kind='SETTINGS' AND h.action LIKE 'MAPS.%'
                    WHEN 'COMPLIANCE_RULES' THEN h.record_kind='SETTINGS' AND h.action LIKE 'COMPLIANCE.%'
                    WHEN 'SETTINGS' THEN h.record_kind='SETTINGS' AND h.action NOT LIKE 'MAPS.%' AND h.action NOT LIKE 'COMPLIANCE.%'
                    ELSE h.record_kind=:kind
                  END
                UNION ALL
                SELECT a.id,a.event_key,a.occurred_at,a.actor_user_id,u.display_name,'ACTIVITY','[]',NULL,NULL
                FROM audit_events a LEFT JOIN app_users u ON u.id=a.actor_user_id
                WHERE a.tenant_id=:tenant AND a.detail->>'branchId'=:branchText AND a.entity_id=:idText
                  AND a.entity_type IN (:legacyTypes)
                  AND CASE
                    WHEN :kind='COST_POLICY' THEN false
                    WHEN :kind='SETTINGS' THEN a.event_key='operating.branch.updated'
                    WHEN :kind='COMPLIANCE_RULES' AND a.entity_type='branch' THEN a.event_key='fleet.compliance.rules_updated'
                    WHEN a.entity_type='document_intake' THEN :kind='INTAKE_'||(a.detail->>'kind')
                    WHEN a.entity_type='operations_agent_proposal' THEN :kind='AGENT_'||(a.detail->>'action')
                    ELSE true
                  END
                UNION ALL
            """ + CostPolicyHistory.ACTIVITY_SQL + """
            ) events
            WHERE cast(:beforeAt AS timestamptz) IS NULL
              OR (occurred_at,id)<(cast(:beforeAt AS timestamptz),cast(:beforeId AS uuid))
            ORDER BY occurred_at DESC,id DESC LIMIT :limit
            """,parameters,(rs,row)->new Entry(rs.getObject(1,UUID.class),rs.getString(2),
                rs.getObject(3,OffsetDateTime.class),rs.getObject(4,UUID.class),rs.getString(5),rs.getString(6),
                JSON.readTree(rs.getString(7)),new Client(rs.getString(8),rs.getString(9))));
        var page=entries.stream().limit(PAGE_SIZE).toList();
        String next=entries.size()>PAGE_SIZE?page.getLast().occurredAt()+"|"+page.getLast().id():null;
        return new Page(page,next);
    }

    private static Cursor cursor(String value) {
        if (value==null) return null;
        try {
            if (value.length()>95) throw new IllegalArgumentException();
            var parts=value.split("\\|",-1);
            if (parts.length!=2) throw new IllegalArgumentException();
            return new Cursor(OffsetDateTime.parse(parts[0]),UUID.fromString(parts[1]));
        } catch (RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Reload the first page of record history");
        }
    }

    private static Map.Entry<String,Kind> type(String key,String permission,String... legacy) {
        return Map.entry(key,new Kind(permission,List.of(legacy)));
    }

    record Kind(String permission,List<String> legacyTypes) { }
    private record Cursor(OffsetDateTime time,UUID id) { }
    record Page(List<Entry> entries,String nextCursor) { }
    record Entry(UUID id,String action,OffsetDateTime occurredAt,UUID actorId,String actorName,String source,JsonNode changes,Client client) { }
    record Client(String browser,String platform) { }
}
