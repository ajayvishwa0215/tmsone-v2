package com.tmsone.platform.assistant;

import static com.tmsone.platform.assistant.AssistantDraftAction.*;

import com.tmsone.platform.agents.AgentAction;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Service
class AssistantDrafts {
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build();

    private static final String READ = """
        SELECT p.*,maker.display_name AS maker,reviewer.display_name AS reviewer,
               p.expires_at<=clock_timestamp() AS expired
        FROM assistant_draft_proposals p
        JOIN app_users maker ON maker.id=p.created_by
        LEFT JOIN app_users reviewer ON reviewer.id=p.decided_by
        WHERE p.tenant_id=? AND p.branch_id=?
        """;

    record Register(boolean enabled, boolean canPropose, boolean canApprove, List<Proposal> proposals) { }
    record Preview(String reference, Map<String,Object> details, String fingerprint) { }
    record Proposal(UUID id, Kind kind, String status, OffsetDateTime createdAt, String createdBy, boolean own,
                    String reference, Map<String,Object> details, String resultReference, String resultScreen, UUID resultId,
                    boolean expired, OffsetDateTime decidedAt, String decidedBy) { }
    private record Saved(UUID requestId, JsonNode input, String fingerprint, Proposal proposal) { }

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final TenantFeatureFlags features;
    private final List<AssistantDraftAction> actions;

    AssistantDrafts(JdbcTemplate jdbc, TenantAccess access, TenantFeatureFlags features, List<AssistantDraftAction> actions) {
        this.jdbc = jdbc;
        this.access = access;
        this.features = features;
        this.actions = actions;
    }

    @Transactional(readOnly=true)
    public Register register(Context scope) {
        Set<String> permissions = workspace(scope);
        if (!features.enabled(scope.tenantId(),Feature.AGENTS)) return new Register(false,false,false,List.of());
        boolean canPropose = permissions.contains("transport.create");
        boolean canApprove = canPropose && permissions.contains("transport.approve");
        var rows = jdbc.query(READ + """
            AND (p.created_by=? OR ?)
            ORDER BY (p.status='PENDING' AND p.expires_at>now()) DESC,p.created_at DESC,p.id LIMIT 150
            """, (rs,index) -> saved(scope,rs).proposal(), scope.tenantId(),scope.branchId(),scope.user().id(),canApprove);
        return new Register(true,canPropose,canApprove,rows);
    }

    @Transactional(readOnly=true)
    public Map<String,List<Option>> options(Context scope, Kind kind, String reference) {
        requireMaker(scope);
        if (reference!=null && reference.length()>120) throw invalid("Enter a reference up to 120 characters");
        return action(kind).options(scope,kind,reference);
    }

    @Transactional(readOnly=true)
    public Preview preview(Context scope, Kind kind, JsonNode input) {
        requireMaker(scope);
        validate(input);
        return prepare(scope,kind,input);
    }

    @Transactional
    public Proposal submit(Context scope, AssistantDraftController.Submit request) {
        requireMaker(scope);
        validate(request.input());
        lockBranch(scope);
        var existing = jdbc.query(READ + " AND p.request_id=?", (rs,index) -> saved(scope,rs),
            scope.tenantId(),scope.branchId(),request.requestId());
        if (!existing.isEmpty()) {
            var saved = existing.getFirst();
            if (saved.proposal().own() && saved.proposal().kind()==request.kind()
                    && canonicalInput(saved.input()).equals(canonicalInput(request.input()))
                    && saved.fingerprint().equals(request.fingerprint())) {
                return saved.proposal();
            }
            throw conflict("This request key has already been used");
        }
        var review = prepare(scope,request.kind(),request.input());
        requireCurrent(review,request.fingerprint());
        var pending = jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM assistant_draft_proposals
                WHERE tenant_id=? AND branch_id=? AND kind=? AND review->>'reference'=?
                  AND status='PENDING' AND expires_at>now())
            """,Boolean.class,scope.tenantId(),scope.branchId(),request.kind().name(),review.reference());
        if (Boolean.TRUE.equals(pending)) throw conflict("A proposal for this action and reference is already pending");
        UUID id = jdbc.queryForObject("""
            INSERT INTO assistant_draft_proposals
                (tenant_id,branch_id,request_id,kind,input,review,fingerprint,created_by)
            VALUES (?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?) RETURNING id
            """,UUID.class,scope.tenantId(),scope.branchId(),request.requestId(),request.kind().name(),
            JSON.writeValueAsString(request.input()),JSON.writeValueAsString(new Review(review.reference(),review.details())),
            review.fingerprint(),scope.user().id());
        audit(scope,id,request.kind(),"requested");
        return find(scope,id,false).proposal();
    }

    @Transactional
    public Proposal decide(Context scope, UUID id, boolean approve) {
        Set<String> permissions = requireMaker(scope);
        require(permissions,"transport.approve");
        lockBranch(scope);
        Saved saved = find(scope,id,true);
        Proposal proposal = saved.proposal();
        if (proposal.own()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"A different user must review this proposal");
        }
        String decision = approve ? "APPROVED" : "REJECTED";
        if (decision.equals(proposal.status())) return proposal;
        if (!"PENDING".equals(proposal.status())) throw conflict("This proposal has already been decided");
        Result result = null;
        if (approve) {
            if (proposal.expired()) throw conflict("This proposal expired. Prepare a new proposal");
            Preview current = prepare(scope,proposal.kind(),saved.input());
            requireCurrent(current,saved.fingerprint());
            result = action(proposal.kind()).apply(scope,proposal.kind(),saved.input(),
                new Review(current.reference(),current.details()),saved.requestId());
        }
        jdbc.update("""
            UPDATE assistant_draft_proposals SET status=?,decided_by=?,decided_at=now(),result=CAST(? AS jsonb)
            WHERE tenant_id=? AND branch_id=? AND id=?
            """,decision,scope.user().id(),result==null ? null : JSON.writeValueAsString(result),
            scope.tenantId(),scope.branchId(),id);
        audit(scope,id,proposal.kind(),approve ? "approved" : "rejected");
        return find(scope,id,false).proposal();
    }

    private Set<String> workspace(Context scope) {
        access.requireBranchPermission(scope.user(),scope.tenantId(),scope.branchId(),"control_tower.view");
        features.requireEnabled(scope.tenantId(),Feature.ASSISTANT);
        Set<String> permissions = Set.copyOf(access.grantsFor(scope.user(),scope.tenantId()).permissionKeys());
        require(permissions,"transport.view");
        return permissions;
    }

    private Set<String> requireMaker(Context scope) {
        Set<String> permissions = workspace(scope);
        features.requireEnabled(scope.tenantId(),Feature.AGENTS);
        require(permissions,"transport.create");
        return permissions;
    }

    private static void require(Set<String> permissions, String key) {
        if (!permissions.contains(key)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Your role cannot perform this action");
    }

    private AssistantDraftAction action(Kind kind) {
        return actions.stream().filter(item -> item.supports(kind)).findFirst().orElseThrow();
    }

    private Preview prepare(Context scope, Kind kind, JsonNode input) {
        Review review = action(kind).preview(scope,kind,input);
        var fingerprint = AgentAction.version(JSON.writeValueAsString(List.of(
            scope.tenantId(),scope.branchId(),kind,canonicalInput(input),review)));
        return new Preview(review.reference(),review.details(),fingerprint);
    }

    private static void requireCurrent(Preview review, String fingerprint) {
        if (!review.fingerprint().equals(fingerprint)) throw conflict("The records changed. Prepare and review a new preview");
        if (review.details().get("blockers") instanceof Collection<?> blockers && !blockers.isEmpty()) {
            throw conflict("Resolve the planning issues before submitting");
        }
    }

    private static void validate(JsonNode input) {
        if (input==null || !input.isObject() || JSON.writeValueAsString(input).length()>16000) {
            throw invalid("Enter valid fields for this action");
        }
    }

    private static String canonicalInput(JsonNode input) {
        return JSON.writeValueAsString(JSON.treeToValue(input,Object.class));
    }

    private void lockBranch(Context scope) {
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? AND active FOR UPDATE",
            UUID.class,scope.tenantId(),scope.branchId());
    }

    private Saved find(Context scope, UUID id, boolean lock) {
        return jdbc.query(READ+" AND p.id=?"+(lock ? " FOR UPDATE OF p" : ""), (rs,index) -> saved(scope,rs),
            scope.tenantId(),scope.branchId(),id).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Proposal not found in this branch"));
    }

    private static Saved saved(Context scope, ResultSet rs) throws SQLException {
        UUID makerId = rs.getObject("created_by",UUID.class);
        Review review = JSON.readValue(rs.getString("review"),Review.class);
        String resultJson = rs.getString("result");
        Result result = resultJson==null ? null : JSON.readValue(resultJson,Result.class);
        Proposal proposal = new Proposal(rs.getObject("id",UUID.class),Kind.valueOf(rs.getString("kind")),
            rs.getString("status"),rs.getObject("created_at",OffsetDateTime.class),rs.getString("maker"),
            makerId.equals(scope.user().id()),review.reference(),review.details(),result==null ? null : result.reference(),
            result==null ? null : result.screen(),result==null ? null : result.id(),rs.getBoolean("expired"),
            rs.getObject("decided_at",OffsetDateTime.class),rs.getString("reviewer"));
        return new Saved(rs.getObject("request_id",UUID.class),JSON.readTree(rs.getString("input")),
            rs.getString("fingerprint"),proposal);
    }

    private void audit(Context scope, UUID id, Kind kind, String status) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,'assistant_draft_proposal',?,jsonb_build_object('branchId',CAST(? AS uuid),'action',CAST(? AS text)))
            """,scope.tenantId(),scope.user().id(),"assistant_draft."+status,id.toString(),scope.branchId(),kind.name());
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT,message);
    }
}
