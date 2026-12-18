package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.conflict;
import static com.tmsone.platform.transport.TransportScheduleTypes.*;
import static com.tmsone.platform.transport.TransportStore.*;

import com.tmsone.platform.agents.AgentAction;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class AgentTripDraft implements AgentAction {
    private final TransportStore store;
    private final TransportSchedulePlanner planner;
    private final TransportScheduling scheduling;

    AgentTripDraft(TransportStore store,TransportSchedulePlanner planner,TransportScheduling scheduling) {
        this.store=store;
        this.planner=planner;
        this.scheduling=scheduling;
    }
    public boolean supports(Kind kind) { return kind==Kind.TRIP_DRAFT; }

    public List<Target> candidates(Context context,Kind kind) {
        var scope=scope(context);
        return store.rows(scope,"""
            SELECT id,reference,pickup_location,delivery_location FROM transport_orders
            WHERE tenant_id=? AND branch_id=? AND status='BOOKED' AND load_id IS NULL AND trip_id IS NULL
              AND pickup_at>? ORDER BY pickup_at,id LIMIT 100
            """,store.localNow(scope)).stream().map(o->new Target(uuid(o,"id"),string(o,"reference"),
            string(o,"pickupLocation")+" → "+o.get("deliveryLocation"))).toList();
    }

    public Snapshot prepare(Context context,Kind kind,UUID source,Integer duration,String message,boolean arabic) {
        var scope=scope(context);
        var plan=planner.plan(scope,input(source,duration));
        var line=plan.lines().getFirst();
        if (line.allocation()!=Allocation.OWN_FLEET) throw conflict("No own-fleet assignment is available: "+line.reason());
        return new Snapshot(AgentAction.version(plan.toString()),line.reference(),line.origin()+" → "+line.destination(),null,null,
            line.vehicle(),line.driver(),line.departure(),line.arrival(),null);
    }

    public AgentAction.Receipt execute(Context context,Kind kind,UUID source,Integer duration,Snapshot snapshot) {
        var scope=scope(context);
        var proposed=scheduling.propose(scope,context.user(),input(source,duration));
        if (!snapshot.version().equals(AgentAction.version(proposed.plan().toString()))) throw conflict("The resource plan changed. Request a new review");
        var trip=scheduling.apply(scope,context.user(),proposed.id()).created().getFirst();
        return new AgentAction.Receipt(trip.tripId(),trip.tripReference());
    }

    private static Input input(UUID source,Integer duration) { return new Input(List.of(source),Mode.OWN_FLEET,duration,null,null); }
    private static TransportScope scope(Context c) { return new TransportScope(c.tenant(),c.branch(),c.user().id()); }
}
