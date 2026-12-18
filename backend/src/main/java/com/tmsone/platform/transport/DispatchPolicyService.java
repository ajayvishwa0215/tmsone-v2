package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.DispatchPolicyTypes.*;
import static com.tmsone.platform.transport.TransportCatalog.conflict;
import static com.tmsone.platform.transport.TransportCatalog.invalid;
import static com.tmsone.platform.transport.TransportStore.amount;
import static com.tmsone.platform.transport.TransportStore.string;
import static com.tmsone.platform.transport.TransportStore.timestamp;
import static com.tmsone.platform.transport.TransportStore.uuid;

import com.tmsone.platform.settings.OperatingSettings;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
class DispatchPolicyService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> PRE_DISPATCH = Set.of("DRAFT", "PLANNED");
    private static final String POLICY = """
        SELECT p.*,author.display_name AS author,approver.display_name AS approver
        FROM transport_dispatch_policies p JOIN app_users author ON author.id=p.created_by
        LEFT JOIN app_users approver ON approver.id=p.published_by
        WHERE p.tenant_id=? AND p.branch_id=?
        """;
    private final JdbcTemplate jdbc;
    private final TransportStore store;
    private final TransportPlanning planning;
    private final OperatingSettings settings;
    private final DispatchRuleEvaluation evaluation;

    DispatchPolicyService(JdbcTemplate jdbc, TransportStore store, TransportPlanning planning,
                          OperatingSettings settings, DispatchRuleEvaluation evaluation) {
        this.jdbc = jdbc;
        this.store = store;
        this.planning = planning;
        this.settings = settings;
        this.evaluation = evaluation;
    }

    @Transactional(readOnly = true)
    public Registry registry(TransportScope scope, boolean mayViewTrips) {
        LocalDate today = store.localNow(scope).toLocalDate();
        List<Policy> versions = jdbc.query(POLICY + " ORDER BY version DESC LIMIT 100", this::policy, scope.tenantId(), scope.branchId());
        List<TripChoice> trips = mayViewTrips ? jdbc.query("""
            SELECT id,reference,status FROM transport_trips WHERE tenant_id=? AND branch_id=? AND status IN ('DRAFT','PLANNED')
            ORDER BY planned_dispatch_at NULLS LAST,reference DESC LIMIT 150
            """, (row,index) -> new TripChoice(row.getObject("id",UUID.class),row.getString("reference"),row.getString("status")),
            scope.tenantId(),scope.branchId()) : List.of();
        return new Registry(today,active(scope,today),independentApproval(scope),versions,trips);
    }

    @Transactional
    public Policy draft(TransportScope scope, DraftInput input) {
        store.lockBranch(scope);
        if (input.effectiveOn().isBefore(store.localNow(scope).toLocalDate())) {
            throw invalid("Choose an effective date on or after the branch business date");
        }
        Rules rules = input.rules();
        if (rules.weightMode()!=Mode.OFF && rules.maxWeightTonnes()==null) throw invalid("Enter a branch weight limit");
        if (rules.reeferMode()!=Mode.OFF && (rules.minTempC()==null || rules.maxTempC()==null
                || rules.minTempC().compareTo(rules.maxTempC())>0)) throw invalid("Enter an ordered reefer temperature range");
        if (rules.weightException() && rules.weightMode()!=Mode.BLOCK || rules.reeferException() && rules.reeferMode()!=Mode.BLOCK) {
            throw invalid("Only a blocking rule can permit an exception");
        }
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_dispatch_policies(tenant_id,branch_id,version,effective_on,change_reason,rules,created_by)
            VALUES (?,?,(SELECT coalesce(max(version),0)+1 FROM transport_dispatch_policies WHERE tenant_id=? AND branch_id=?),?,?,cast(? AS jsonb),?)
            RETURNING id
            """,UUID.class,scope.tenantId(),scope.branchId(),scope.tenantId(),scope.branchId(),input.effectiveOn(),
            input.changeReason().strip(),JSON.writeValueAsString(rules),scope.userId());
        store.audit(scope,"dispatch_policy.drafted","transport_dispatch_policy",id);
        return find(scope,id);
    }

    @Transactional
    public Policy publish(TransportScope scope, UUID id) {
        store.lockBranch(scope);
        Policy policy = find(scope,id);
        if (policy.publishedAt()!=null) return policy;
        if (policy.effectiveOn().isBefore(store.localNow(scope).toLocalDate())) {
            throw conflict("This effective date has passed. Create a new version with a current or future date");
        }
        if (scope.userId().equals(policy.createdBy()) && independentApproval(scope)) {
            throw conflict("The branch requires a different user to approve this policy");
        }
        jdbc.update("""
            UPDATE transport_dispatch_policies SET published_by=?,published_at=now() WHERE tenant_id=? AND branch_id=? AND id=?
            """,scope.userId(),scope.tenantId(),scope.branchId(),id);
        store.audit(scope,"dispatch_policy.published","transport_dispatch_policy",id);
        return find(scope,id);
    }

    @Transactional(readOnly = true)
    public Assessment preview(TransportScope scope, UUID id, UUID tripId) {
        Policy policy = find(scope,id);
        var trip = store.tripHeader(scope,tripId);
        requirePreDispatch(trip);
        return assess(scope,trip,policy,store.localNow(scope),false);
    }

    @Transactional(readOnly = true)
    public TripReview review(TransportScope scope, UUID tripId) {
        var trip = store.tripHeader(scope,tripId);
        Assessment current = null;
        if (PRE_DISPATCH.contains(trip.get("status"))) {
            LocalDateTime now = store.localNow(scope);
            current = assess(scope,trip,active(scope,now.toLocalDate()),now,true);
        }
        return new TripReview(current,history(scope,tripId));
    }

    @Transactional
    public Evidence acceptEvidence(TransportScope scope, UUID tripId, EvidenceInput input) {
        store.lockBranch(scope);
        requirePreDispatch(store.tripHeader(scope,tripId));
        if (input.customsClearance()==null && input.measuredWeightTonnes()==null && input.reeferTemperatureC()==null) {
            throw invalid("Record a customs decision, measured weight or reefer temperature");
        }
        if (input.customsClearance()==Clearance.CLEARED && (input.clearanceReference()==null
                || input.clearanceReference().isBlank() || input.clearanceExpiresOn()==null)) {
            throw invalid("A cleared customs decision needs the clearance reference and expiry date");
        }
        LocalDateTime now = store.localNow(scope);
        validateObservation(input.measuredWeightTonnes(),input.weightObservedAt(),now);
        validateObservation(input.reeferTemperatureC(),input.temperatureObservedAt(),now);
        var values = new EvidenceInput(input.sourceReference().strip(),input.customsClearance(),
            input.clearanceReference()==null ? null : input.clearanceReference().strip(),input.clearanceExpiresOn(),
            input.measuredWeightTonnes(),input.reeferTemperatureC(),input.weightObservedAt(),input.temperatureObservedAt());
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_dispatch_evidence(tenant_id,branch_id,trip_id,evidence,accepted_by)
            VALUES (?,?,?,cast(? AS jsonb),?) RETURNING id
            """,UUID.class,scope.tenantId(),scope.branchId(),tripId,JSON.writeValueAsString(values),scope.userId());
        store.audit(scope,"dispatch_evidence.accepted","transport_dispatch_evidence",id);
        return latestEvidence(scope,tripId);
    }

    @Transactional
    public ExceptionApproval approveException(TransportScope scope,UUID tripId,ExceptionInput input) {
        store.lockBranch(scope);
        var trip = store.tripHeader(scope,tripId);
        if (!"PLANNED".equals(trip.get("status"))) throw conflict("Only a planned trip can receive a dispatch exception");
        LocalDateTime now = store.localNow(scope);
        Assessment check = assess(scope,trip,active(scope,now.toLocalDate()),now,true);
        if (check.policy()==null || !check.policy().id().equals(input.policyId())
                || !Objects.equals(evidenceId(check.evidence()),input.evidenceId())) {
            throw conflict("The policy or evidence changed. Review the current findings first");
        }
        if (check.exception()!=null) return check.exception();
        if (!check.mayApproveException()) throw conflict("The current blocks do not permit a dispatch exception");
        String reason = input.reason().strip();
        if (reason.length()<10) throw invalid("Explain the dispatch exception in at least ten characters");
        UUID id = jdbc.queryForObject("""
            INSERT INTO transport_dispatch_exceptions
                (tenant_id,branch_id,trip_id,policy_id,evidence_id,trip_changed_at,covered_findings,reason,approved_by)
            VALUES (?,?,?,?,?,?,?,?,?) RETURNING id
            """,UUID.class,scope.tenantId(),scope.branchId(),tripId,check.policy().id(),evidenceId(check.evidence()),
            trip.get("updatedAt"),covered(check.findings()),reason,scope.userId());
        store.audit(scope,"dispatch_exception.approved","transport_dispatch_exception",id);
        return findException(scope,trip,check.policy(),check.evidence(),check.findings());
    }

    // Called while the existing dispatch transaction holds the branch lock.
    boolean checkDispatch(TransportScope scope, UUID tripId, Map<String,Object> trip) {
        LocalDateTime now = store.localNow(scope);
        Policy policy = active(scope,now.toLocalDate());
        if (policy==null) return false;
        Assessment check = assess(scope,trip,policy,now,true);
        ExceptionApproval exception = check.exception();
        String outcome = check.blocked() ? "BLOCK" : exception==null ? "ALLOW" : "EXCEPTION";
        UUID decision = jdbc.queryForObject("""
            INSERT INTO transport_dispatch_decisions
                (tenant_id,branch_id,trip_id,policy_id,evidence_id,exception_id,evaluated_by,outcome,findings)
            VALUES (?,?,?,?,?,?,?,?,cast(? AS jsonb)) RETURNING id
            """,UUID.class,scope.tenantId(),scope.branchId(),tripId,policy.id(),evidenceId(check.evidence()),
            exception==null ? null : exception.id(),scope.userId(),outcome,JSON.writeValueAsString(check.findings()));
        store.audit(scope,"dispatch_decision."+outcome.toLowerCase(java.util.Locale.ROOT),"transport_dispatch_decision",decision);
        if (check.blocked()) throw new BlockedDispatch();
        if (exception!=null) {
            jdbc.update("UPDATE transport_dispatch_exceptions SET used_at=now() WHERE tenant_id=? AND branch_id=? AND trip_id=? AND id=?",
                scope.tenantId(),scope.branchId(),tripId,exception.id());
        }
        return true;
    }

    private Assessment assess(TransportScope scope,Map<String,Object> trip,Policy policy,LocalDateTime now,boolean allowException) {
        UUID tripId = uuid(trip,"id");
        Evidence evidence = latestEvidence(scope,tripId);
        List<Finding> findings = new ArrayList<>();
        try {
            planning.requireReady(scope,tripId);
            findings.add(new Finding("BASE_READINESS",Outcome.PASS,"READY",false,List.of()));
        } catch (ResponseStatusException blocked) {
            if (blocked.getStatusCode()!=HttpStatus.BAD_REQUEST && blocked.getStatusCode()!=HttpStatus.CONFLICT) throw blocked;
            findings.add(new Finding("BASE_READINESS",Outcome.BLOCK,"NOT_READY",false,
                List.of(Objects.toString(blocked.getReason(),""))));
        }
        if (policy==null) return new Assessment(null,evidence,findings,null,false);
        findings.addAll(evaluation.evaluate(policy.rules(),evidence,now,conditions(scope,trip,policy.rules())));
        var blocks = findings.stream().filter(item -> item.outcome()==Outcome.BLOCK).toList();
        boolean mayApprove = !blocks.isEmpty() && blocks.stream().allMatch(Finding::exceptionAllowed);
        ExceptionApproval exception = allowException && mayApprove ? findException(scope,trip,policy,evidence,findings) : null;
        return new Assessment(policy,evidence,findings,exception,mayApprove && exception==null);
    }

    private DispatchRuleEvaluation.Conditions conditions(TransportScope scope,Map<String,Object> trip,Rules rules) {
        UUID tripId = uuid(trip,"id");
        String equipment = string(trip,"equipment");
        boolean crossesBranch = "INTER_BRANCH".equals(trip.get("purpose")) || (rules.customsMode()!=Mode.OFF
            && rules.customsScope()==CustomsScope.INTER_BRANCH && store.linkedOrders(scope,tripId).stream()
                .anyMatch(order -> "INTER_BRANCH".equals(order.get("serviceType"))));
        var assets = store.rows(scope,"""
            SELECT r.code, r.kind, r.capacity_tonnes, least(r.expiry_date,r.insurance_expiry,r.medical_expiry,
                s.blocking_due_on) AS valid_through
            FROM transport_resources r LEFT JOIN fleet_resource_readiness s
                ON (s.tenant_id,s.branch_id,s.resource_id)=(r.tenant_id,r.branch_id,r.id)
            WHERE r.tenant_id=? AND r.branch_id=? AND r.id IN (?,?,?,?) ORDER BY r.code
            """,uuid(trip,"vehicleId"),uuid(trip,"trailerId"),uuid(trip,"driverId"),uuid(trip,"helperId"));
        BigDecimal assetCapacity = assets.stream().filter(row -> !"DRIVER".equals(row.get("kind")))
            .map(row -> amount(row,"capacityTonnes")).filter(value -> value.signum()>0)
            .min(BigDecimal::compareTo).orElse(null);
        LocalDateTime plannedAt = timestamp(trip,"plannedDispatchAt");
        return new DispatchRuleEvaluation.Conditions(crossesBranch,"REEFER".equals(equipment),amount(trip,"weightTonnes"),
            assetCapacity,plannedAt,assets.stream().map(row ->
                new DispatchRuleEvaluation.Credential(string(row,"code"),(LocalDate)row.get("validThrough"))).toList());
    }

    private ExceptionApproval findException(TransportScope scope,Map<String,Object> trip,Policy policy,
                                             Evidence evidence,List<Finding> findings) {
        return jdbc.query("""
            SELECT x.id,x.reason,u.display_name,x.approved_at FROM transport_dispatch_exceptions x
            JOIN app_users u ON u.id=x.approved_by WHERE x.tenant_id=? AND x.branch_id=? AND x.trip_id=?
                AND x.policy_id=? AND x.evidence_id IS NOT DISTINCT FROM CAST(? AS uuid)
                AND x.trip_changed_at=? AND x.covered_findings=? AND x.used_at IS NULL
            ORDER BY x.approved_at DESC LIMIT 1
            """,(row,n) -> new ExceptionApproval(row.getObject(1,UUID.class),row.getString(2),row.getString(3),
                row.getObject(4,OffsetDateTime.class)),scope.tenantId(),scope.branchId(),uuid(trip,"id"),policy.id(),
                evidenceId(evidence),trip.get("updatedAt"),covered(findings)).stream().findFirst().orElse(null);
    }

    private List<PriorDecision> history(TransportScope scope,UUID tripId) {
        return jdbc.query("""
            SELECT d.id,d.outcome,d.decided_at,d.findings::text,p.version,actor.display_name AS evaluator,
                e.id AS evidence_id,e.evidence::text,e.accepted_at,reviewer.display_name AS evidence_author,
                x.id AS exception_id,x.reason,x.approved_at,approver.display_name AS exception_author
            FROM transport_dispatch_decisions d JOIN transport_dispatch_policies p
                ON (p.tenant_id,p.branch_id,p.id)=(d.tenant_id,d.branch_id,d.policy_id)
            JOIN app_users actor ON actor.id=d.evaluated_by
            LEFT JOIN transport_dispatch_evidence e
                ON (e.tenant_id,e.branch_id,e.trip_id,e.id)=(d.tenant_id,d.branch_id,d.trip_id,d.evidence_id)
            LEFT JOIN app_users reviewer ON reviewer.id=e.accepted_by
            LEFT JOIN transport_dispatch_exceptions x
                ON (x.tenant_id,x.branch_id,x.trip_id,x.id)=(d.tenant_id,d.branch_id,d.trip_id,d.exception_id)
            LEFT JOIN app_users approver ON approver.id=x.approved_by
            WHERE d.tenant_id=? AND d.branch_id=? AND d.trip_id=? ORDER BY d.decided_at DESC,d.id DESC LIMIT 30
            """,(row,n) -> {
                UUID e = row.getObject("evidence_id",UUID.class);
                UUID x = row.getObject("exception_id",UUID.class);
                return new PriorDecision(row.getObject("id",UUID.class),row.getInt("version"),row.getString("outcome"),
                    row.getString("evaluator"),row.getObject("decided_at",OffsetDateTime.class), e==null ? null : readEvidence(row,e),
                    x==null ? null : new ExceptionApproval(x,row.getString("reason"),row.getString("exception_author"),
                        row.getObject("approved_at",OffsetDateTime.class)),
                    JSON.readValue(row.getString("findings"),new TypeReference<List<Finding>>() {}));
            },scope.tenantId(),scope.branchId(),tripId);
    }

    private Evidence latestEvidence(TransportScope scope,UUID tripId) {
        return jdbc.query("""
            SELECT e.id,e.evidence::text,e.accepted_at,u.display_name AS evidence_author FROM transport_dispatch_evidence e
            JOIN app_users u ON u.id=e.accepted_by WHERE e.tenant_id=? AND e.branch_id=? AND e.trip_id=?
            ORDER BY e.accepted_at DESC,e.id DESC LIMIT 1
            """,(row,n) -> readEvidence(row,row.getObject("id",UUID.class)),scope.tenantId(),scope.branchId(),tripId)
            .stream().findFirst().orElse(null);
    }

    private static Evidence readEvidence(ResultSet row,UUID id) throws SQLException {
        return new Evidence(id,JSON.readValue(row.getString("evidence"),EvidenceInput.class),row.getString("evidence_author"),
            row.getObject("accepted_at",OffsetDateTime.class));
    }

    private Policy active(TransportScope scope,LocalDate today) {
        return jdbc.query(POLICY + " AND published_at IS NOT NULL AND effective_on<=? ORDER BY effective_on DESC,version DESC LIMIT 1",
            this::policy,scope.tenantId(),scope.branchId(),today).stream().findFirst().orElse(null);
    }

    private Policy find(TransportScope scope,UUID id) {
        return jdbc.query(POLICY + " AND p.id=?",this::policy,scope.tenantId(),scope.branchId(),id).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"The policy version is not in this branch"));
    }

    private Policy policy(ResultSet row,int index) throws SQLException {
        return new Policy(row.getObject("id",UUID.class),row.getInt("version"),row.getObject("effective_on",LocalDate.class),
            row.getString("change_reason"),JSON.readValue(row.getString("rules"),Rules.class),row.getObject("created_by",UUID.class),
            row.getString("author"),row.getObject("created_at",OffsetDateTime.class),row.getString("approver"),
            row.getObject("published_at",OffsetDateTime.class));
    }

    private boolean independentApproval(TransportScope scope) {
        return settings.defaults(scope.tenantId(),scope.branchId()).independentApprover();
    }

    private static String covered(List<Finding> findings) {
        return findings.stream().filter(item -> item.outcome()==Outcome.BLOCK)
            .map(item -> item.rule()+"/"+item.reason()).collect(Collectors.joining(","));
    }

    private static UUID evidenceId(Evidence evidence) { return evidence==null ? null : evidence.id(); }

    private static void validateObservation(BigDecimal value,LocalDateTime observedAt,LocalDateTime now) {
        if (value!=null && observedAt==null) throw invalid("Record when the reading was observed");
        if (observedAt!=null && observedAt.isAfter(now)) throw invalid("An observation cannot be in the future");
    }

    private static void requirePreDispatch(Map<String,Object> trip) {
        if (!PRE_DISPATCH.contains(trip.get("status"))) throw conflict("Evidence is only reviewed before dispatch");
    }

    static final class BlockedDispatch extends ResponseStatusException {
        BlockedDispatch() { super(HttpStatus.CONFLICT,"Dispatch is blocked. Review the recorded policy decision on the trip"); }
    }
}
