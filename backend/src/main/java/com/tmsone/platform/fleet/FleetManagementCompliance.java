package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetManagementInputs.*;
import static com.tmsone.platform.fleet.FleetManagementResources.*;

import com.tmsone.platform.master.MasterCatalog;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

@Service
class FleetManagementCompliance {
    private static final int MAX_FILE_SIZE = 8 * 1024 * 1024;
    private static final String SELECT_RECORDS = """
        SELECT c.id,c.reference,c.resource_id AS "resourceId",r.name AS "resourceName",r.code AS "resourceCode",
            r.kind AS "resourceKind",c.parent_id AS "parentId",p.reference AS "parentReference",
            c.record_type AS "recordType",c.requirement,c.due_date AS "dueDate",c.valid_until AS "validUntil",
            c.document_type_id AS "documentTypeId",c.document_type_snapshot->>'code' AS "documentTypeCode",
            c.priority,c.status,c.owner,c.external_reference AS "externalReference",c.notes,c.blocking,
            CASE WHEN c.status='RESOLVED' THEN NULL
                ELSE coalesce(CASE WHEN c.status='VALID' THEN c.valid_until END,c.due_date)
                    - (now() AT TIME ZONE b.timezone)::date END AS "daysRemaining",
            coalesce(c.blocking AND c.status <> 'RESOLVED' AND (
                (c.status='VALID' AND c.valid_until < (now() AT TIME ZONE b.timezone)::date)
                OR (c.status <> 'VALID' AND c.due_date <= (now() AT TIME ZONE b.timezone)::date)
            ),false) AS "dispatchBlocked"
        FROM fleet_compliance_records c
        JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id) = (c.tenant_id,c.branch_id,c.resource_id)
        JOIN branches b ON (b.tenant_id,b.id) = (c.tenant_id,c.branch_id)
        LEFT JOIN fleet_compliance_records p ON (p.tenant_id,p.branch_id,p.id) = (c.tenant_id,c.branch_id,c.parent_id)
        WHERE c.tenant_id=:tenant AND c.branch_id=:branch
        """;

    private final FleetManagementResources resources;
    private final NamedParameterJdbcTemplate jdbc;
    private final MasterCatalog masters;
    private static final JsonMapper JSON=JsonMapper.builder().build();

    FleetManagementCompliance(FleetManagementResources resources, JdbcTemplate template,MasterCatalog masters) {
        this.resources = resources;
        jdbc = new NamedParameterJdbcTemplate(template);
        this.masters=masters;
    }

    List<Map<String, Object>> list(FleetManagementScope scope, UUID resourceId) {
        var params = scope.parameters();
        if (resourceId != null) {
            resources.resource(scope, resourceId);
            params.addValue("resource", resourceId);
        }
        return jdbc.queryForList(SELECT_RECORDS + (resourceId == null ? "" : " AND c.resource_id=:resource")
            + " ORDER BY c.status='RESOLVED', c.due_date, c.reference", params);
    }

    Map<String, Object> detail(FleetManagementScope scope, UUID recordId) {
        Map<String, Object> record = record(scope, recordId);
        var p = scope.parameters().addValue("id", recordId);
        return Map.of("record", record,
            "events", jdbc.queryForList("""
                SELECT e.id,e.event_type AS type,e.detail,u.display_name AS "actorName",e.created_at AS "createdAt"
                FROM fleet_compliance_events e LEFT JOIN app_users u ON u.id=e.actor_user_id
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.compliance_id=:id
                ORDER BY e.created_at DESC,e.id LIMIT 150
                """, p),
            "evidence", jdbc.queryForList("""
                SELECT id,file_name AS "fileName",content_type AS "contentType",description,created_at AS "createdAt",
                    octet_length(payload) AS size
                FROM fleet_compliance_evidence WHERE tenant_id=:tenant AND branch_id=:branch AND compliance_id=:id
                ORDER BY created_at DESC,id
                """, p),
            "followUps", jdbc.queryForList(SELECT_RECORDS + " AND c.parent_id=:id ORDER BY c.due_date,c.reference", p));
    }

    @Transactional
    public Map<String, Object> create(FleetManagementScope scope, ComplianceInput input) {
        resources.lockBranch(scope);
        var resource=resources.resource(scope, input.resourceId());
        var document=input.documentTypeId()==null?null:masters.requireActive(scope.tenantId(),scope.branchId(),input.documentTypeId(),"DOCUMENT_TYPE");
        if (document!=null && (!"DOCUMENT".equals(input.recordType())
                || !document.details().path("appliesTo").asText("").equals(resource.get("kind"))))
            throw invalid("Select a document type that applies to this fleet resource");
        if ("INCIDENT".equals(input.recordType()) && input.dueDate().isAfter(resources.today(scope))) {
            throw invalid("A safety event cannot be recorded in the future");
        }
        if (input.parentId() != null) {
            var parent = record(scope, input.parentId());
            if (!input.resourceId().equals(parent.get("resourceId"))) throw invalid("The follow-up subject must match its parent record");
        }
        ComplianceRules rules = rules(scope);
        var p = scope.parameters().addValue("resource", input.resourceId()).addValue("parent", input.parentId())
            .addValue("type", input.recordType()).addValue("requirement", document==null?input.requirement().strip():document.name()).addValue("due", input.dueDate())
            .addValue("priority", input.priority()).addValue("status", input.status()).addValue("owner", input.owner().strip())
            .addValue("external", clean(input.externalReference())).addValue("notes", clean(input.notes()))
            .addValue("blocks",document!=null&&document.details().hasNonNull("blocking")
                ? document.details().path("blocking").asBoolean():blockedByPolicy(rules, input.recordType(), input.priority()))
            .addValue("document",input.documentTypeId()).addValue("snapshot",document==null?null:JSON.writeValueAsString(document));
        UUID id = jdbc.queryForObject("""
            INSERT INTO fleet_compliance_records(tenant_id,branch_id,resource_id,parent_id,record_type,requirement,
                due_date,priority,status,owner,external_reference,notes,blocking,document_type_id,document_type_snapshot)
            VALUES (:tenant,:branch,:resource,:parent,:type,:requirement,:due,:priority,:status,:owner,:external,:notes,:blocks,
                :document,cast(:snapshot AS jsonb))
            RETURNING id
            """, p, UUID.class);
        event(scope, id, "CREATED", clean(input.notes()));
        if (input.parentId() != null) event(scope, input.parentId(), "FOLLOW_UP", record(scope, id).get("reference").toString());
        resources.audit(scope, "fleet.compliance.created", "compliance", id);
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> action(FleetManagementScope scope, UUID id, ComplianceAction request) {
        resources.lockBranch(scope);
        Map<String, Object> current = record(scope, id);
        String before = current.get("status").toString();
        String type = current.get("recordType").toString();
        LocalDate validity = null;
        String next;
        String notes = clean(request.notes());
        switch (request.action()) {
            case "SUBMIT_REVIEW" -> {
                requireState(before, "OPEN", "SCHEDULED", "EVIDENCE_REQUIRED");
                next = "UNDER_REVIEW";
            }
            case "REQUEST_EVIDENCE" -> {
                requireState(before, "OPEN", "SCHEDULED", "UNDER_REVIEW");
                next = "EVIDENCE_REQUIRED";
            }
            case "APPROVE" -> {
                requireState(before, "UNDER_REVIEW");
                requireEvidence(scope, id);
                validity = request.validUntil();
                if ("DOCUMENT".equals(type) && validity == null) throw invalid("Enter the document expiry date");
                if (validity != null && validity.isBefore(resources.today(scope))) throw invalid("Validity must extend through today or later");
                next = "VALID";
            }
            case "RESOLVE" -> {
                requireState(before, "OPEN", "SCHEDULED", "EVIDENCE_REQUIRED", "UNDER_REVIEW", "VALID");
                if (notes == null) throw invalid("Enter closure notes");
                requireEvidence(scope, id);
                next = "RESOLVED";
            }
            case "REOPEN" -> {
                requireState(before, "RESOLVED", "VALID");
                if (notes == null) throw invalid("Enter the reason for reopening the record");
                next = "OPEN";
            }
            default -> throw invalid("Unsupported compliance action");
        }
        jdbc.update("""
            UPDATE fleet_compliance_records SET status=:status,valid_until=:valid,updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, scope.parameters().addValue("id", id).addValue("status", next).addValue("valid", validity));
        if ("VALID".equals(next) && "DOCUMENT".equals(type)) syncExpiry(scope, current, validity);
        String detail = before + " → " + next;
        if (validity != null) detail += " · " + validity;
        if (notes != null) detail += " · " + notes;
        event(scope, id, request.action(), detail);
        resources.audit(scope, "fleet.compliance." + request.action().toLowerCase(Locale.ROOT), "compliance", id);
        return detail(scope, id);
    }

    @Transactional
    public Map<String, Object> attach(FleetManagementScope scope, UUID id, MultipartFile file, String description) throws IOException {
        resources.lockBranch(scope);
        Map<String, Object> current = record(scope, id);
        if ("RESOLVED".equals(current.get("status"))) throw conflict("Reopen this record before adding evidence");
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_SIZE) throw invalid("Choose one evidence file up to 8 MB");
        if (description != null && description.strip().length() > 500) throw invalid("Evidence description must be 500 characters or fewer");
        byte[] content = file.getBytes();
        String format = evidenceType(content);
        String name = clean(file.getOriginalFilename());
        if (name != null) {
            name = name.replace('\\', '/');
            name = clean(name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", ""));
        }
        if (name == null) name = "evidence";
        if (name.length() > 180) name = name.substring(0, 180);
        UUID evidenceId = jdbc.queryForObject("""
            INSERT INTO fleet_compliance_evidence(tenant_id,branch_id,compliance_id,file_name,content_type,payload,description,actor_user_id)
            VALUES (:tenant,:branch,:id,:name,:format,:data,:description,:actor) RETURNING id
            """, scope.parameters().addValue("id", id).addValue("name", name).addValue("format", format)
            .addValue("data", content).addValue("description", clean(description)), UUID.class);
        event(scope, id, "EVIDENCE_ADDED", name);
        resources.audit(scope, "fleet.compliance.evidence_added", "compliance_evidence", evidenceId);
        return detail(scope, id);
    }

    Evidence download(FleetManagementScope scope, UUID id, UUID evidenceId) {
        List<Evidence> matches = jdbc.query("""
            SELECT file_name,content_type,payload FROM fleet_compliance_evidence
            WHERE tenant_id=:tenant AND branch_id=:branch AND compliance_id=:id AND id=:evidence
            """, scope.parameters().addValue("id", id).addValue("evidence", evidenceId),
            (rs,row) -> new Evidence(rs.getString(1), rs.getString(2), rs.getBytes(3)));
        if (matches.isEmpty()) throw notFound("Evidence");
        return matches.getFirst();
    }

    ComplianceRules rules(FleetManagementScope scope) {
        List<ComplianceRules> saved = jdbc.query("""
            SELECT reminder_days, attention_days, urgent_days, block_expired_documents, block_critical_defects, require_closure_evidence
            FROM fleet_compliance_rules WHERE tenant_id=:tenant AND branch_id=:branch
            """, scope.parameters(), (rs,row) -> new ComplianceRules(rs.getInt(1),rs.getInt(2),rs.getInt(3),
            rs.getBoolean(4),rs.getBoolean(5),rs.getBoolean(6)));
        return saved.isEmpty() ? new ComplianceRules(30, 14, 7, true, true, true) : saved.getFirst();
    }

    @Transactional
    public ComplianceRules saveRules(FleetManagementScope scope, ComplianceRules rules) {
        if (rules.reminderDays() < rules.attentionDays() || rules.attentionDays() < rules.urgentDays()) {
            throw invalid("Reminder days must be at least attention days, and attention days at least urgent days");
        }
        resources.lockBranch(scope);
        var p = scope.parameters().addValue("reminder", rules.reminderDays()).addValue("attention", rules.attentionDays())
            .addValue("urgent", rules.urgentDays()).addValue("documents", rules.blockExpiredDocuments())
            .addValue("defects", rules.blockCriticalDefects()).addValue("evidence", rules.requireClosureEvidence());
        jdbc.update("""
            INSERT INTO fleet_compliance_rules(tenant_id,branch_id,reminder_days,attention_days,urgent_days,block_expired_documents,
                block_critical_defects,require_closure_evidence)
            VALUES (:tenant,:branch,:reminder,:attention,:urgent,:documents,:defects,:evidence)
            ON CONFLICT(tenant_id,branch_id) DO UPDATE
                SET reminder_days=excluded.reminder_days,attention_days=excluded.attention_days,urgent_days=excluded.urgent_days,
                block_expired_documents=excluded.block_expired_documents,block_critical_defects=excluded.block_critical_defects,
                require_closure_evidence=excluded.require_closure_evidence,updated_at=now()
            """, p);
        jdbc.update("""
            UPDATE fleet_compliance_records SET blocking=CASE WHEN record_type='DOCUMENT' THEN :documents
                ELSE (:defects AND priority='CRITICAL') END
            WHERE tenant_id=:tenant AND branch_id=:branch
            """, p);
        resources.audit(scope, "fleet.compliance.rules_updated", "branch", scope.branchId());
        return rules;
    }

    private void requireEvidence(FleetManagementScope scope, UUID id) {
        if (!rules(scope).requireClosureEvidence()) return;
        Boolean evidence = jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM fleet_compliance_evidence WHERE tenant_id=:tenant AND branch_id=:branch AND compliance_id=:id)
            """, scope.parameters().addValue("id", id), Boolean.class);
        if (!Boolean.TRUE.equals(evidence)) throw conflict("Attach closure evidence before completing this action");
    }

    private Map<String, Object> record(FleetManagementScope scope, UUID id) {
        return resources.one(SELECT_RECORDS + " AND c.id=:id", scope.parameters().addValue("id", id), "Compliance record");
    }

    private void event(FleetManagementScope scope, UUID id, String event, String detail) {
        jdbc.update("""
            INSERT INTO fleet_compliance_events(tenant_id,branch_id,compliance_id,event_type,detail,actor_user_id)
            VALUES (:tenant,:branch,:id,:event,:detail,:actor)
            """, scope.parameters().addValue("id", id).addValue("event", event)
            .addValue("detail", detail == null ? null : detail.substring(0, Math.min(detail.length(), 4000))));
    }

    private static void requireState(String current, String... permitted) {
        if (!Arrays.asList(permitted).contains(current)) throw conflict("This action is unavailable for the current compliance status");
    }

    private static boolean blockedByPolicy(ComplianceRules rules, String type, String priority) {
        return "DOCUMENT".equals(type) ? rules.blockExpiredDocuments() : rules.blockCriticalDefects() && "CRITICAL".equals(priority);
    }

    private void syncExpiry(FleetManagementScope scope, Map<String, Object> record, LocalDate date) {
        String requirement = record.get("requirement").toString().toLowerCase(Locale.ROOT);
        boolean driver = "DRIVER".equals(record.get("resourceKind"));
        String column = switch (requirement) {
            case "heavy vehicle licence" -> driver ? "expiry_date" : null;
            case "vehicle registration" -> driver ? null : "expiry_date";
            case "motor insurance" -> driver ? null : "insurance_expiry";
            case "driver medical certificate" -> driver ? "medical_expiry" : null;
            default -> null;
        };
        if (column == null || date == null) return;
        jdbc.update("UPDATE transport_resources SET " + column + "=:date WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id",
            scope.parameters().addValue("date", date).addValue("id", record.get("resourceId")));
    }

    private static String evidenceType(byte[] bytes) {
        if (starts(bytes, 0x25, 0x50, 0x44, 0x46, 0x2D)) return "application/pdf";
        if (starts(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) return "image/png";
        if (starts(bytes, 0xFF, 0xD8, 0xFF)) return "image/jpeg";
        throw invalid("Choose a PDF, PNG or JPEG evidence file");
    }

    private static boolean starts(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) return false;
        for (int i = 0; i < signature.length; i++) {
            if ((bytes[i] & 0xff) != signature[i]) return false;
        }
        return true;
    }

    record Evidence(String filename, String type, byte[] bytes) { }
}
