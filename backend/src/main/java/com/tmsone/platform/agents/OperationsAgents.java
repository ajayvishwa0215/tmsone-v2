package com.tmsone.platform.agents;

import static com.tmsone.platform.agents.AgentAction.*;
import static com.tmsone.platform.agents.OperationsAgentController.*;

import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
class OperationsAgents {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String READ="""
        SELECT p.id,p.kind,p.inputs::text,p.reviewed_snapshot::text,p.receipt::text,p.status,p.requested_at,p.expires_at,
               p.requested_by,p.decided_at,p.decided_by,p.decision_note,m.display_name AS maker,a.display_name AS reviewer,
               p.expires_at<=clock_timestamp() AS expired
        FROM operations_agent_proposals p
        JOIN app_users m ON m.id=p.requested_by LEFT JOIN app_users a ON a.id=p.decided_by
        WHERE p.tenant_id=? AND p.branch_id=?
        """;

    record Proposal(UUID id,Kind kind,Input input,Snapshot snapshot,Receipt receipt,String status,String requestedAt,
                    String expiresAt,boolean expired,UUID requestedBy,String maker,String decidedAt,String reviewer,String decisionNote) { }
    record VisibleKind(Kind kind,boolean canSubmit,boolean canApprove,boolean canReject) { }
    record Register(UUID actor,List<VisibleKind> actions,List<Proposal> proposals) { }

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final List<AgentAction> actions;
    private final TenantFeatureFlags features;
    OperationsAgents(JdbcTemplate jdbc,TenantAccess access,List<AgentAction> actions,TenantFeatureFlags features) {
        this.jdbc=jdbc;
        this.access=access;
        this.actions=actions;
        this.features=features;
    }

    @Transactional(readOnly=true)
    public Register register(Context c) {
        requireWorkspace(c);
        boolean schedulingEnabled=features.enabled(c.tenant(),Feature.SCHEDULING);
        List<VisibleKind> eligible=Arrays.stream(Kind.values()).filter(kind->allowed(c,kind.permission("view")))
            .map(kind->{
                boolean canCreate=allowed(c,kind.permission("create"));
                boolean canReview=canCreate && allowed(c,kind.permission("approve"));
                boolean workflowAvailable=kind!=Kind.TRIP_DRAFT || schedulingEnabled;
                return new VisibleKind(kind,canCreate && workflowAvailable,canReview && workflowAvailable,canReview);
            }).toList();
        if (eligible.isEmpty()) return new Register(c.user().id(),List.of(),List.of());
        String placeholders=String.join(",",Collections.nCopies(eligible.size(),"?"));
        List<Object> args=new ArrayList<>(List.of(c.tenant(),c.branch()));
        eligible.forEach(kind->args.add(kind.kind().name()));
        var proposals=jdbc.query(READ+" AND p.kind IN ("+placeholders+") ORDER BY p.requested_at DESC,p.id LIMIT 150",
            (row,index)->proposal(row),args.toArray());
        return new Register(c.user().id(),eligible,proposals);
    }

    @Transactional(readOnly=true)
    public List<Target> candidates(Context c,Kind kind) {
        requireMaker(c,kind);
        return action(kind).candidates(c,kind);
    }

    @Transactional(readOnly=true)
    public Snapshot preview(Context c,Input input) {
        requireMaker(c,input.kind());
        validate(input);
        return prepare(c,input);
    }

    @Transactional
    public Proposal submit(Context c,Submit request) {
        Input input=request.input();
        requireMaker(c,input.kind());
        validate(input);
        lockBranch(c);
        var existing=jdbc.query(READ+" AND p.request_id=?", (row,index)->proposal(row),c.tenant(),c.branch(),request.requestId());
        if (!existing.isEmpty()) {
            var saved=existing.getFirst();
            if (c.user().id().equals(saved.requestedBy())&&input.equals(saved.input())&&request.expected().equals(saved.snapshot())) return saved;
            throw conflict("The request key is already in use");
        }
        Snapshot snapshot=prepare(c,input);
        if (!snapshot.equals(request.expected())) throw conflict("The source changed before submission. Preview the action again");
        var pending=jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM operations_agent_proposals WHERE tenant_id=? AND branch_id=?
                AND kind=? AND source_id=? AND status='PENDING' AND expires_at>clock_timestamp())
            """,Boolean.class,c.tenant(),c.branch(),input.kind().name(),input.sourceId());
        if (Boolean.TRUE.equals(pending)) throw conflict("This record already has a pending proposal for the same action");
        UUID id=jdbc.queryForObject("""
            INSERT INTO operations_agent_proposals(tenant_id,branch_id,request_id,kind,source_id,inputs,reviewed_snapshot,requested_by)
            VALUES(?,?,?,?,?,cast(? AS jsonb),cast(? AS jsonb),?) RETURNING id
            """,UUID.class,c.tenant(),c.branch(),request.requestId(),input.kind().name(),input.sourceId(),
            JSON.writeValueAsString(input),JSON.writeValueAsString(snapshot),c.user().id());
        audit(c,"requested",id,input.kind());
        return find(c,id);
    }

    @Transactional
    public Proposal decide(Context c,UUID id,Decide request) {
        requireWorkspace(c);
        lockBranch(c);
        Proposal row=find(c,id);
        require(c,row.kind().permission("view"));
        require(c,row.kind().permission("approve"));
        require(c,row.kind().permission("create"));
        if (request.approve()) requireScheduling(c,row.kind());
        if (row.requestedBy().equals(c.user().id())) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"A different user must review this proposal");
        if (!"PENDING".equals(row.status())) {
            if ((request.approve()&&"APPLIED".equals(row.status()))||(!request.approve()&&"REJECTED".equals(row.status()))) return row;
            throw conflict("This proposal has already been decided");
        }
        Receipt receipt=null;
        if (request.approve()) {
            if (row.expired()) throw conflict("This proposal expired. Prepare a new proposal");
            Snapshot refreshed=prepare(c,row.input());
            if (!refreshed.equals(row.snapshot())) throw conflict("Source data or assigned resources changed. Prepare a new proposal");
            receipt=action(row.kind()).execute(c,row.kind(),row.input().sourceId(),row.input().duration(),refreshed);
        }
        jdbc.update("""
            UPDATE operations_agent_proposals SET status=?,decided_by=?,decided_at=now(),decision_note=?,receipt=cast(? AS jsonb)
            WHERE tenant_id=? AND branch_id=? AND id=?
            """,request.approve()?"APPLIED":"REJECTED",c.user().id(),request.reason().strip(),
            receipt==null?null:JSON.writeValueAsString(receipt),c.tenant(),c.branch(),id);
        audit(c,request.approve()?"applied":"rejected",id,row.kind());
        return find(c,id);
    }

    private void validate(Input input) {
        if (input.kind()==Kind.TRIP_DRAFT && input.duration()==null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter an estimated trip duration");
        if (input.kind()==Kind.DRIVER_MESSAGE && (input.message()==null || input.message().isBlank()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter the message the reviewer will see");
    }
    private Snapshot prepare(Context c,Input input) {
        return action(input.kind()).prepare(c,input.kind(),input.sourceId(),input.duration(),input.message(),input.arabic());
    }
    private AgentAction action(Kind kind) {
        return actions.stream().filter(item->item.supports(kind)).findFirst().orElseThrow();
    }
    private Proposal find(Context c,UUID id) {
        return jdbc.query(READ+" AND p.id=?",(row,index)->proposal(row),c.tenant(),c.branch(),id).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"This proposal is outside the current branch"));
    }
    private static Proposal proposal(ResultSet row) throws SQLException {
        String receipt=row.getString("receipt");
        var decided=row.getObject("decided_at",OffsetDateTime.class);
        return new Proposal(row.getObject("id",UUID.class),Kind.valueOf(row.getString("kind")),
            JSON.readValue(row.getString("inputs"),Input.class),JSON.readValue(row.getString("reviewed_snapshot"),Snapshot.class),
            receipt==null?null:JSON.readValue(receipt,Receipt.class),row.getString("status"),
            row.getObject("requested_at",OffsetDateTime.class).toString(),row.getObject("expires_at",OffsetDateTime.class).toString(),
            row.getBoolean("expired"),row.getObject("requested_by",UUID.class),row.getString("maker"),
            decided==null?null:decided.toString(),row.getString("reviewer"),row.getString("decision_note"));
    }
    private void audit(Context c,String verb,UUID id,Kind kind) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES(?,?,?,'operations_agent_proposal',?,jsonb_build_object('branchId',cast(? as uuid),'action',cast(? as text)))
            """,c.tenant(),c.user().id(),"operations_agent."+verb,id.toString(),c.branch(),kind.name());
    }
    private void lockBranch(Context c) {
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? AND active FOR UPDATE",
            UUID.class,c.tenant(),c.branch());
    }
    private void requireMaker(Context c,Kind kind) {
        requireWorkspace(c);
        require(c,kind.permission("view"));
        require(c,kind.permission("create"));
        requireScheduling(c,kind);
    }
    private void requireScheduling(Context c,Kind kind) {
        if (kind==Kind.TRIP_DRAFT) features.requireEnabled(c.tenant(),Feature.SCHEDULING);
    }
    private void requireWorkspace(Context c) {
        require(c,"control_tower.view");
        require(c,"transport.view");
        features.requireEnabled(c.tenant(),Feature.AGENTS);
    }
    private void require(Context c,String permission) { access.requireBranchPermission(c.user(),c.tenant(),c.branch(),permission); }
    private boolean allowed(Context c,String permission) {
        try { require(c,permission); return true; }
        catch (ResponseStatusException denial) {
            if (denial.getStatusCode().equals(HttpStatus.FORBIDDEN)) return false;
            throw denial;
        }
    }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
}
