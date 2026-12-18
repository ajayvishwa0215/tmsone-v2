package com.tmsone.platform.audit;

import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.GridRules.Rule;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.web.server.ResponseStatusException;

final class AuditTrailQuery {
    private AuditTrailQuery() { }

    private static final String TIMELINE = """
        WITH raw AS (
            SELECT a.id,a.occurred_at,a.event_key AS event,a.entity_type,a.entity_id AS reference,
                a.actor_user_id,u.display_name AS actor,u.username,'ACTIVITY'::text AS source,
                NULL::text AS record_kind,
                CASE a.entity_type
                    WHEN 'document_intake' THEN a.detail->>'kind'
                    WHEN 'operations_agent_proposal' THEN a.detail->>'action'
                END AS legacy_kind
            FROM audit_events a LEFT JOIN app_users u ON u.id=a.actor_user_id
            WHERE a.tenant_id=:tenant
              AND (a.detail->>'branchId'=:branchText OR (
                :iamManager AND a.detail->>'branchId' IS NULL AND (
                    a.entity_type IN ('role','tenant_membership','user','tenant','authentication')
                    OR (a.entity_type='branch' AND a.entity_id=:branchText)
                    OR (a.entity_type='operating_settings' AND a.entity_id=:tenantText)
                    OR (a.entity_type='number_series' AND a.event_key='settings.number_series.updated')
                )
              ))
              AND (NOT :iamManager OR NOT EXISTS (
                SELECT 1 FROM iam_record_history h WHERE h.tenant_id=:tenant AND h.id=a.id
              ))
            UNION ALL
            SELECT h.id,h.occurred_at,h.action,k.kind,h.record_id::text,h.actor_user_id,
                coalesce(h.actor_name,u.display_name),u.username,'CHANGE',k.kind,NULL
            FROM record_history h LEFT JOIN app_users u ON u.id=h.actor_user_id
            CROSS JOIN LATERAL (
                SELECT CASE
                    WHEN h.record_kind='SETTINGS' AND h.action LIKE 'MAPS.%' THEN 'MAP_SETTINGS'
                    WHEN h.record_kind='SETTINGS' AND h.action LIKE 'COMPLIANCE.%' THEN 'COMPLIANCE_RULES'
                    ELSE h.record_kind
                END AS kind
            ) k
            WHERE h.tenant_id=:tenant AND h.branch_id=:branch
            UNION ALL
            SELECT h.id,h.occurred_at,h.action,h.record_kind,h.record_id::text,h.actor_user_id,
                coalesce(h.actor_name,u.display_name),u.username,'IAM_CHANGE',h.record_kind,NULL
            FROM iam_record_history h LEFT JOIN app_users u ON u.id=h.actor_user_id
            WHERE :iamManager AND h.tenant_id=:tenant AND (h.record_kind<>'BRANCH' OR h.record_id=:branch)
        ), classified AS (
            SELECT raw.*, upper(regexp_replace(event,'^.*[.]','')) AS verb,
                CASE WHEN reference ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
                     THEN CAST(reference AS uuid) END AS record_uuid,
                CASE
                    WHEN entity_type IN ('SETTINGS','DISPATCH_POLICY','operating_settings','transport_dispatch_policy')
                         OR event ~ '^(settings|operating|dispatch_policy)[.]' THEN 'SETTINGS'
                    WHEN source='IAM_CHANGE' OR event ~ '^(iam|tenant|branch|auth)[.]' THEN 'IAM'
                    WHEN entity_type IN ('MASTER','CUSTOMER','master_data_record','transport_customer')
                         OR event ~ '^master[.]' THEN 'MASTER_DATA'
                    WHEN entity_type IN ('MAP_SETTINGS','CONNECTOR','INTEGRATION_DELIVERY','OUTBOX_EVENT','digital_outbox')
                         OR entity_type LIKE 'integration_%' OR event ~ '^integration[.]' THEN 'INTEGRATIONS'
                    WHEN entity_type LIKE 'REPORT_%' OR entity_type LIKE 'analytics_%'
                         OR event ~ '^analytics[.]' THEN 'ANALYTICS'
                    WHEN entity_type LIKE 'AGENT_%' OR event ~ '^operations_agent[.]' THEN 'AI'
                    WHEN entity_type IN ('RATE','CONTRACT','INVOICE','SETTLEMENT','COST','COST_POLICY','PROFITABILITY_PERIOD','ACCOUNTING_MAPPING')
                         OR entity_type LIKE 'commercial_%' OR event ~ '^commercial[.]' THEN 'COMMERCIAL'
                    WHEN entity_type IN ('WORKSHOP_JOB','WORKSHOP_SCHEDULE','SPARE_PART','PURCHASE_REQUEST','STOCK_MOVEMENT',
                            'TYRE','FUEL_FILL','FUEL_IMPORT','FLEET_ODOMETER','tyre')
                         OR entity_type ~ '^fleet_(work|service|spare|parts|stock|tyre|fuel|odometer)'
                         OR event ~ '^(workshop|parts|fleet[.](workshop|parts|tyre|fuel|odometer))[.]' THEN 'FLEET_CARE'
                    WHEN entity_type IN ('VEHICLE','TRAILER','DRIVER','COMPLIANCE','COMPLIANCE_RULES','FLEET_COST',
                            'compliance','transport_resource','resource')
                         OR entity_type LIKE 'fleet_%' OR event ~ '^fleet[.]' THEN 'FLEET'
                    WHEN entity_type IN ('ORDER','LOAD','TRIP','POD','PARTIAL_POD','SCHEDULE_PROPOSAL')
                         OR entity_type LIKE 'transport_%' OR event ~ '^(order|load|trip|pod|linehaul|ltl|schedule|dispatch_[a-z]+|carrier_recovery)[.]'
                         THEN 'TRANSPORT'
                    WHEN entity_type IN ('CARRIER','TENDER','DOCUMENT','TEMPLATE','PORTAL_REQUEST','PORTAL_THREAD',
                            'DRIVER_INCIDENT','DRIVER_EXPENSE','PARTNER','document_template')
                         OR entity_type LIKE 'INTAKE_%' OR entity_type LIKE 'digital_%'
                         OR event ~ '^(digital|driver|document_template)[.]' THEN 'DIGITAL'
                    ELSE 'OTHER'
                END AS module
            FROM raw
            WHERE (CAST(:fromAt AS timestamptz) IS NULL OR occurred_at>=CAST(:fromAt AS timestamptz))
              AND (CAST(:untilAt AS timestamptz) IS NULL OR occurred_at<CAST(:untilAt AS timestamptz))
              AND CASE WHEN :system THEN actor_user_id IS NULL
                       ELSE CAST(:actor AS uuid) IS NULL OR actor_user_id=CAST(:actor AS uuid) END
        ), visible AS (
            SELECT classified.*
            FROM classified
            WHERE :iamManager OR
                CASE
                    WHEN entity_type IN ('INTAKE_CARRIER_INVOICE','INTAKE_ORDER','INTAKE_DELIVERY_NOTE','document_intake')
                        THEN :digital AND CASE coalesce(record_kind,'INTAKE_'||legacy_kind)
                            WHEN 'INTAKE_CARRIER_INVOICE' THEN :finance
                            WHEN 'INTAKE_ORDER' THEN :transport
                            WHEN 'INTAKE_DELIVERY_NOTE' THEN :transport
                            ELSE false END
                    WHEN module='AI' THEN :controlTower AND :transport
                        AND CASE coalesce(record_kind,'AGENT_'||legacy_kind)
                            WHEN 'AGENT_INVOICE_DRAFT' THEN :finance
                            WHEN 'AGENT_DRIVER_MESSAGE' THEN :digital
                            WHEN 'AGENT_POD_FOLLOW_UP' THEN :digital
                            WHEN 'AGENT_TRIP_DRAFT' THEN true
                            ELSE false END
                    WHEN entity_type IN ('SCHEDULE_PROPOSAL','transport_schedule_proposal')
                        THEN :transport AND :scheduling AND EXISTS (
                            SELECT 1 FROM transport_schedule_proposals s
                            WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.created_by=:viewer
                              AND s.id=classified.record_uuid
                        )
                    WHEN entity_type IN ('DOCUMENT','digital_document','document')
                        THEN :digital AND (:finance OR (
                            EXISTS (SELECT 1 FROM digital_documents d
                                WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND d.id=classified.record_uuid
                                  AND d.link_type<>'INVOICE')
                            AND NOT EXISTS (
                                SELECT 1 FROM record_history h CROSS JOIN LATERAL jsonb_array_elements(h.changes) fields
                                WHERE h.tenant_id=:tenant AND h.branch_id=:branch AND h.record_kind='DOCUMENT'
                                  AND h.record_id=classified.record_uuid AND fields->>'field'='link_type'
                                  AND 'INVOICE' IN (fields->>'before',fields->>'after')
                            )
                        ))
                    WHEN entity_type IN ('TEMPLATE','document_template','PARTNER','partner_account','digital_partner_account')
                        THEN :digitalConfigure
                    WHEN module='ANALYTICS' THEN :analytics AND EXISTS (
                        SELECT 1 FROM (
                            SELECT id,owner_id,definition,'REPORT_VIEW' AS kind FROM analytics_saved_views
                            WHERE tenant_id=:tenant AND branch_id=:branch
                            UNION ALL
                            SELECT id,owner_id,definition,'REPORT_SCHEDULE' FROM analytics_report_schedules
                            WHERE tenant_id=:tenant AND branch_id=:branch
                            UNION ALL
                            SELECT id,owner_id,definition,'REPORT_RUN' FROM analytics_report_runs
                            WHERE tenant_id=:tenant AND branch_id=:branch
                        ) report
                        WHERE report.id=classified.record_uuid AND report.owner_id=:viewer AND report.kind=classified.record_kind
                          AND report.definition->>'source' IN (:reportSources)
                    )
                    WHEN module IN ('SETTINGS','MASTER_DATA') THEN :settings
                    WHEN module='TRANSPORT' THEN :transport
                    WHEN module='FLEET' THEN :fleet
                    WHEN module='FLEET_CARE' THEN :fleetCare
                    WHEN module='COMMERCIAL' THEN :finance
                    WHEN module='INTEGRATIONS' THEN :integrations
                    WHEN module='DIGITAL' THEN :digital
                    ELSE false
                END
        ), labelled AS (
            SELECT visible.*,
                CASE
                    WHEN verb IN ('CREATE','INSERT') THEN 'CREATED'
                    WHEN verb IN ('UPDATE','EDIT','CHANGED','SETTINGS_UPDATED') THEN 'UPDATED'
                    WHEN verb IN ('DELETE','REMOVE','REMOVED') THEN 'DELETED'
                    WHEN verb='APPROVE' THEN 'APPROVED'
                    WHEN verb='REJECT' THEN 'REJECTED'
                    WHEN verb='DISPATCH' THEN 'DISPATCHED'
                    WHEN verb IN ('CANCEL','CANCELED') THEN 'CANCELLED'
                    WHEN verb='DRAFT' THEN 'DRAFTED'
                    WHEN verb='COMPLETE' THEN 'COMPLETED'
                    WHEN verb='PUBLISH' THEN 'PUBLISHED'
                    WHEN verb='CONFIRM' THEN 'CONFIRMED'
                    WHEN verb='SETTLE' THEN 'SETTLED'
                    WHEN verb='CLOSE' THEN 'CLOSED'
                    WHEN verb='ISSUE' THEN 'ISSUED'
                    WHEN verb='DELIVER' THEN 'DELIVERED'
                    WHEN verb='SUBMIT' THEN 'SUBMITTED'
                    WHEN verb='REOPEN' THEN 'REOPENED'
                    WHEN verb='RESOLVE' THEN 'RESOLVED'
                    WHEN verb='ACCEPT' THEN 'ACCEPTED'
                    WHEN verb='RETURN' THEN 'RETURNED'
                    WHEN verb='VERIFY' THEN 'VERIFIED'
                    WHEN verb='AWARD' THEN 'AWARDED'
                    WHEN verb='APPLY' THEN 'APPLIED'
                    WHEN verb='BOOK' THEN 'BOOKED'
                    ELSE verb
                END AS action
            FROM visible
        )
        """;

    private static final String RECORD_LABEL = recordLabel();

    private static final String ENTRY_PROJECTION = """
        SELECT id,occurred_at,event,module,action,entity_type,reference,actor_user_id,actor,source,record_kind,legacy_kind,
               record_uuid,
        """ + RECORD_LABEL + """
            AS display_reference
        """;

    enum Sort {
        TIME("''"),
        EVENT("event"),
        USER("coalesce(nullif(actor,''), CASE WHEN actor_user_id IS NULL THEN :systemLabel ELSE :unknownLabel END)"),
        RECORD("coalesce(display_reference, reference, '')"),
        MODULE("coalesce(jsonb_extract_path_text(CAST(:moduleLabels AS jsonb),module), module)"),
        ACTION("coalesce(jsonb_extract_path_text(CAST(:actionLabels AS jsonb),action), action)");

        private final String expression;
        Sort(String expression) { this.expression = expression; }
    }

    enum Direction { ASC, DESC }

    private static final String SEARCH_COLUMNS = """
        concat_ws(' ',event,module,action,entity_type,reference,display_reference,actor,username,actor_user_id,
            translate(event,'._','  '))
        """;
    private static final String SEARCH_EVENT = "concat_ws(' ',event,translate(event,'._','  '),action)";
    private static final String SEARCH_RECORD = "concat_ws(' ',display_reference,reference,entity_type)";
    private static final String SEARCH_USER = "concat_ws(' ',actor,username,CASE WHEN actor_user_id IS NULL THEN :systemLabel END)";

    static String entries(Sort sort, Direction direction, List<Rule> rules, ZoneId zone, MapSqlParameterSource parameters) {
        // Column expressions and operators are selected from fixed lists. User values are bound separately.
        return TIMELINE + ", projected AS (" + ENTRY_PROJECTION + """
            ,username
            FROM labelled r
            WHERE (CAST(:module AS text) IS NULL OR module=:module)
              AND (CAST(:action AS text) IS NULL OR action=:action)
              AND occurred_at<=CAST(:snapshot AS timestamptz)
        ), matched AS (
            SELECT projected.*,lower(%s) COLLATE "C" AS sort_value FROM projected
            WHERE (:q='' OR strpos(%s,:q)>0)
              AND (:eventQuery='' OR strpos(%s,:eventQuery)>0)
              AND (:recordQuery='' OR strpos(%s,:recordQuery)>0)
              AND (:userQuery='' OR strpos(%s,:userQuery)>0)
              %s
        )
        SELECT * FROM matched
        WHERE CAST(:beforeAt AS timestamptz) IS NULL OR (sort_value,occurred_at,id,source) %s
            (CAST(:beforeValue AS text) COLLATE "C",CAST(:beforeAt AS timestamptz),CAST(:beforeId AS uuid),CAST(:beforeSource AS text))
        ORDER BY sort_value %s,occurred_at %s,id %s,source %s
        LIMIT :limit
        """.formatted(sort.expression, searchable(SEARCH_COLUMNS), searchable(SEARCH_EVENT), searchable(SEARCH_RECORD),
            searchable(SEARCH_USER), gridConditions(rules,zone,parameters), direction == Direction.ASC ? ">" : "<",
            direction, direction, direction, direction);
    }

    private static String gridConditions(List<Rule> rules, ZoneId zone, MapSqlParameterSource parameters) {
        var sql = new StringBuilder();
        for (int index=0; index<rules.size(); index++) {
            Rule rule = rules.get(index);
            String parameter = "gridRule" + index;
            String condition = switch (rule.column()) {
                case "TIME" -> dateCondition(rule,parameter,zone,parameters);
                case "EVENT" -> textCondition(rule,parameter,
                    List.of("event","translate(event,'._','  ')","action",
                        "jsonb_extract_path_text(CAST(:actionLabels AS jsonb),action)",
                        "jsonb_extract_path_text(CAST(:moduleLabels AS jsonb),module)"),"event",parameters);
                case "USER" -> textCondition(rule,parameter,List.of(Sort.USER.expression,"username"),
                    Sort.USER.expression,parameters);
                case "RECORD" -> textCondition(rule,parameter,List.of("display_reference","reference","entity_type"),
                    "coalesce(nullif(display_reference,''),reference)",parameters);
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid audit column");
            };
            sql.append(" AND ").append(condition);
        }
        return sql.toString();
    }

    private static String textCondition(Rule rule, String parameter, List<String> candidates, String visible,
                                        MapSqlParameterSource parameters) {
        if (rule.operator() == GridRules.Operator.EMPTY) return "nullif(btrim(" + visible + "),'') IS NULL";
        if (rule.operator() == GridRules.Operator.NOT_EMPTY) return "nullif(btrim(" + visible + "),'') IS NOT NULL";
        if (rule.operator() == GridRules.Operator.ONE_OF) {
            parameters.addValue(parameter,rule.values().stream().map(GridRules::fold).toList());
        } else {
            parameters.addValue(parameter,GridRules.fold(rule.value()));
        }
        String value = searchable("c.value");
        String test = switch (rule.operator()) {
            case CONTAINS -> "strpos(" + value + ",:" + parameter + ")>0";
            case EQUALS -> value + "=:" + parameter;
            case STARTS_WITH -> "starts_with(" + value + ",:" + parameter + ")";
            case ONE_OF -> value + " IN (:" + parameter + ")";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid text filter");
        };
        return "EXISTS (SELECT 1 FROM (VALUES (" + String.join("),(",candidates) + ")) AS c(value) WHERE " + test + ")";
    }

    private static String dateCondition(Rule rule, String parameter, ZoneId zone, MapSqlParameterSource parameters) {
        if (rule.operator() == GridRules.Operator.EMPTY) return "occurred_at IS NULL";
        if (rule.operator() == GridRules.Operator.NOT_EMPTY) return "occurred_at IS NOT NULL";
        parameters.addValue("gridZone",zone.getId());
        String day = "CAST(occurred_at AT TIME ZONE :gridZone AS date)";
        if (rule.operator() == GridRules.Operator.ONE_OF) {
            parameters.addValue(parameter,rule.values().stream().map(AuditTrailQuery::filterDate).toList());
            return day + " IN (:" + parameter + ")";
        }
        String operator = switch (rule.operator()) {
            case EQUALS -> "=";
            case GTE -> ">=";
            case LTE -> "<=";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid date filter");
        };
        parameters.addValue(parameter,filterDate(rule.value()));
        return day + operator + "CAST(:" + parameter + " AS date)";
    }

    private static LocalDate filterDate(String value) {
        try {
            String normalized = GridRules.fold(value);
            if (!normalized.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || normalized.startsWith("0000"))
                throw new DateTimeParseException("Expected a four-digit year",normalized,0);
            return LocalDate.parse(normalized);
        } catch (DateTimeParseException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid audit date");
        }
    }

    private static String searchable(String expression) {
        return "lower(translate(normalize(" + expression
            + ",NFKC),'٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹','01234567890123456789'))";
    }

    static final String DETAIL = TIMELINE + ENTRY_PROJECTION + """
        FROM labelled r WHERE r.id=:eventId AND r.source=:eventSource
        """;

    private static String recordLabel() {
        // These identifiers and aliases are derived only from the application-owned record catalogs.
        StringBuilder sql = new StringBuilder("""
            CASE WHEN r.entity_type IN ('ROLE','role') THEN
                (SELECT name FROM roles WHERE tenant_id=:tenant AND id=r.record_uuid)
            """);
        AuditRecordLinks.BRANCH_TARGETS.forEach((kind,target) -> {
            var policy = RecordHistory.kind(kind);
            var aliases = new ArrayList<>(policy.legacyTypes());
            aliases.add(kind);
            sql.append("""
                WHEN r.entity_type IN ('%s') AND '%s' IN (:referencePermissions) THEN
                    (SELECT %s FROM %s WHERE tenant_id=:tenant AND branch_id=:branch AND id=r.record_uuid)
                """.formatted(String.join("','",aliases),policy.permission(),target.label(),target.table()));
        });
        return sql.append("END").toString();
    }

    static final String OPTIONS = TIMELINE + """
        SELECT 'actor' AS option_type,coalesce(actor_user_id::text,'system') AS option_id,actor AS label,NULL::text AS module
        FROM (
            SELECT DISTINCT ON (actor_user_id) actor_user_id,actor
            FROM labelled ORDER BY actor_user_id,occurred_at DESC,id DESC,source DESC
        ) recent
        UNION ALL
        SELECT 'action',action,NULL,module FROM labelled GROUP BY action,module
        ORDER BY option_type,module,label,option_id
        """;
}
