package com.tmsone.platform.digital;

import com.tmsone.platform.agents.AgentAction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class AgentDriverAction implements AgentAction {
    private static final String TRIP="""
        SELECT t.id,t.reference,t.driver_id,t.helper_id,t.status,v.name AS driver,t.updated_at
        FROM transport_trips t JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.driver_id)
        WHERE t.tenant_id=? AND t.branch_id=? AND t.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
        """;
    private static final String PROOF="""
        SELECT o.id,o.reference,t.id AS trip_id,t.reference AS trip_reference,o.updated_at,t.driver_id,t.helper_id,
               t.status,v.name AS driver
        FROM transport_orders o JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
        JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.driver_id)
        WHERE o.tenant_id=? AND o.branch_id=? AND o.status NOT IN ('DELIVERED','CLOSED','CANCELLED')
          AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
          AND NOT EXISTS (SELECT 1 FROM transport_pods p WHERE (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,t.id,o.id))
          AND NOT EXISTS (SELECT 1 FROM transport_consignment_legs l WHERE (l.tenant_id,l.branch_id,l.trip_id,l.order_id)=(o.tenant_id,o.branch_id,t.id,o.id))
          AND NOT EXISTS (SELECT 1 FROM transport_order_handoffs h
            WHERE (h.tenant_id,h.branch_id,h.target_trip_id,h.order_id)=(o.tenant_id,o.branch_id,t.id,o.id) AND h.kind='SECONDARY')
        """;
    private final JdbcTemplate jdbc;
    private final DigitalAccess access;
    private final DigitalDriverOperations operations;

    AgentDriverAction(JdbcTemplate jdbc,DigitalAccess access,DigitalDriverOperations operations) {
        this.jdbc=jdbc;
        this.access=access;
        this.operations=operations;
    }
    public boolean supports(Kind kind) { return kind==Kind.DRIVER_MESSAGE||kind==Kind.POD_FOLLOW_UP; }

    public List<Target> candidates(Context c,Kind kind) {
        access.require(c.user(),c.tenant(),c.branch(),"view",null);
        return jdbc.query(sql(kind)+(kind==Kind.DRIVER_MESSAGE?" ORDER BY t.updated_at DESC":" ORDER BY o.updated_at DESC")+" LIMIT 100",
            (rs,i)->target(rs),c.tenant(),c.branch());
    }

    public Snapshot prepare(Context c,Kind kind,UUID source,Integer duration,String message,boolean arabic) {
        access.require(c.user(),c.tenant(),c.branch(),"view",null);
        return jdbc.query(sql(kind)+(kind==Kind.DRIVER_MESSAGE?" AND t.id=?":" AND o.id=?"),rs->{
            if (!rs.next()) throw stale();
            var target=target(rs);
            String content=kind==Kind.DRIVER_MESSAGE?message.strip():
                arabic?"الرجاء تسجيل إثبات التسليم للطلب "+target.reference()+" في رحلة "+rs.getString("trip_reference")+"."
                    :"Please record proof of delivery for order "+target.reference()+" on trip "+rs.getString("trip_reference")+".";
            String state=rs.getString("updated_at")+"/"+rs.getString("driver_id")+"/"+rs.getString("helper_id")
                +"/"+rs.getString("status")+"/"+target.detail();
            return new Snapshot(AgentAction.version(state),target.reference(),target.detail(),null,null,null,rs.getString("driver"),
                null,null,content);
        },c.tenant(),c.branch(),source);
    }

    public Receipt execute(Context c,Kind kind,UUID source,Integer duration,Snapshot snapshot) {
        var scope=access.require(c.user(),c.tenant(),c.branch(),"create",null);
        UUID trip=kind==Kind.DRIVER_MESSAGE?source:jdbc.query(PROOF+" AND o.id=?",
            rs->{ if(!rs.next()) throw stale(); return rs.getObject("trip_id",UUID.class); },c.tenant(),c.branch(),source);
        var result=operations.message(scope,Objects.requireNonNull(trip),new DigitalDriverInputs.Message(snapshot.message()));
        return new Receipt(trip,(String)result.get("reference"));
    }
    private static Target target(ResultSet rs) throws SQLException {
        return new Target(rs.getObject("id",UUID.class),rs.getString("reference"),rs.getString("driver"));
    }
    private static String sql(Kind kind) { return kind==Kind.DRIVER_MESSAGE?TRIP:PROOF; }
    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"The driver assignment or proof requirement changed. Review a new proposal");
    }
}
