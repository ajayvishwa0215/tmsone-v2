package com.tmsone.platform.commercial;

import com.tmsone.platform.commercial.CommercialCostModels.Scope;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class MultimodalShipmentCosts {
    private static final String SHIPMENT = """
        SELECT s.order_id,o.reference AS shipment_reference,s.mode,s.booking_reference,s.inbound_trip_id,s.outbound_trip_id,
               inbound.reference AS inbound_reference,outbound.reference AS outbound_reference
        FROM transport_multimodal_shipments s
        JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(s.tenant_id,s.branch_id,s.order_id)
        JOIN transport_trips inbound ON (inbound.tenant_id,inbound.branch_id,inbound.id)=(s.tenant_id,s.branch_id,s.inbound_trip_id)
        LEFT JOIN transport_trips outbound ON (outbound.tenant_id,outbound.branch_id,outbound.id)=(s.tenant_id,s.branch_id,s.outbound_trip_id)
        WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.order_id IN (:orders)
        """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate db;

    MultimodalShipmentCosts(JdbcTemplate jdbc, NamedParameterJdbcTemplate db) {
        this.jdbc = jdbc;
        this.db = db;
    }

    enum Kind { ESTIMATE, ACTUAL }

    record MainCostInput(@NotNull @DecimalMin("0") @Digits(integer=14, fraction=2) BigDecimal amount,
                         @NotBlank @Size(max=240) String reference, @Size(max=2000) String notes) { }

    record MainCost(BigDecimal amount, String reference, String notes) { }

    record Leg(String leg, String mode, String reference, UUID tripId, BigDecimal estimatedCost, BigDecimal actualCost) { }

    record Summary(String shipmentReference, String currency, List<Leg> legs, BigDecimal totalEstimatedCost,
                   BigDecimal totalActualCost, long estimatedLegCount, long actualLegCount,
                   MainCost mainEstimate, MainCost mainActual) { }

    private record Shipment(UUID orderId, String reference, String mode, String bookingReference, UUID inboundTripId, UUID outboundTripId,
                            String inboundReference, String outboundReference) { }

    private record RoadCost(UUID tripId, BigDecimal estimate, BigDecimal actual) { }

    private record RecordedCost(UUID orderId, Kind kind, String currency, MainCost cost) { }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Summary get(Scope scope, UUID orderId) {
        Shipment shipment = shipment(scope, orderId, false);
        return summary(scope, shipment, recordedCosts(scope, orderId));
    }

    Map<UUID,Summary> forOrders(UUID tenant, UUID branch, String currency, List<UUID> orderIds) {
        if (orderIds.isEmpty()) return Map.of();
        var shipments = shipments(tenant, branch, orderIds, false);
        if (shipments.isEmpty()) return Map.of();
        var recorded = recordedCosts(tenant, branch, currency, orderIds).stream()
            .collect(Collectors.groupingBy(RecordedCost::orderId));
        var tripIds = shipments.stream().flatMap(shipment -> Stream.of(shipment.inboundTripId(), shipment.outboundTripId()))
            .filter(Objects::nonNull).distinct().toList();
        var roads = roadCosts(tenant, branch, tripIds);
        return shipments.stream().collect(Collectors.toMap(Shipment::orderId,
            shipment -> summary(currency, shipment, recorded.getOrDefault(shipment.orderId(), List.of()), roads)));
    }

    @Transactional
    public Summary saveMainCost(Scope scope, UUID orderId, Kind kind, MainCostInput input) {
        Shipment shipment = shipment(scope, orderId, true);
        var recorded = recordedCosts(scope, orderId);
        MainCost previous = mainCost(recorded, kind);
        MainCost next = new MainCost(input.amount(), input.reference().strip(),
            input.notes() == null || input.notes().isBlank() ? null : input.notes().strip());
        if (previous != null && previous.amount().compareTo(next.amount()) == 0
                && previous.reference().equals(next.reference()) && Objects.equals(previous.notes(), next.notes())) {
            return summary(scope, shipment, recorded);
        }
        if (kind == Kind.ACTUAL && (previous == null || previous.amount().compareTo(next.amount()) != 0
                || !previous.reference().equals(next.reference())) && hasLiveSettlement(scope, orderId)) {
            throw MainLegCarrierSettlement.problem("MAIN_LEG_COST_LOCKED",
                "The main-leg amount and invoice reference are locked while a carrier settlement is active or paid");
        }
        jdbc.update("""
            INSERT INTO transport_multimodal_main_costs(tenant_id,branch_id,order_id,kind,amount,currency,reference,notes,updated_by)
            VALUES (?,?,?,?,?,?,?,?,?)
            ON CONFLICT (tenant_id,branch_id,order_id,kind) DO UPDATE SET amount=EXCLUDED.amount,
                reference=EXCLUDED.reference,notes=EXCLUDED.notes,updated_by=EXCLUDED.updated_by,updated_at=now()
            """, scope.tenantId(), scope.branchId(), orderId, kind.name(), next.amount(), scope.currency(),
            next.reference(), next.notes(), scope.actor());
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'commercial.multimodal_cost.saved','transport_order',?,jsonb_build_object(
                'branchId',CAST(? AS uuid),'kind',CAST(? AS text),'currency',CAST(? AS text),
                'previousAmount',CAST(? AS numeric),'amount',CAST(? AS numeric),
                'previousReference',CAST(? AS text),'reference',CAST(? AS text)))
            """, scope.tenantId(), scope.actor(), orderId.toString(), scope.branchId(), kind.name(), scope.currency(),
            amount(previous), next.amount(), previous == null ? null : previous.reference(), next.reference());
        return summary(scope, shipment, recordedCosts(scope, orderId));
    }

    private boolean hasLiveSettlement(Scope scope, UUID orderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM commercial_settlements
                WHERE tenant_id=? AND branch_id=? AND main_leg_order_id=? AND status<>'VOID')
            """, Boolean.class, scope.tenantId(),scope.branchId(),orderId));
    }

    private Shipment shipment(Scope scope, UUID orderId, boolean forWrite) {
        return shipments(scope.tenantId(), scope.branchId(), List.of(orderId), forWrite).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Multimodal shipment not found"));
    }

    private List<Shipment> shipments(UUID tenant, UUID branch, List<UUID> orderIds, boolean forWrite) {
        return db.query(SHIPMENT + (forWrite ? " FOR UPDATE OF s" : ""), parameters(tenant, branch).addValue("orders", orderIds),
            (rs, n) -> new Shipment(rs.getObject("order_id", UUID.class), rs.getString("shipment_reference"),
                rs.getString("mode"), rs.getString("booking_reference"),
                rs.getObject("inbound_trip_id", UUID.class), rs.getObject("outbound_trip_id", UUID.class),
                rs.getString("inbound_reference"), rs.getString("outbound_reference")));
    }

    private List<RecordedCost> recordedCosts(Scope scope, UUID orderId) {
        return recordedCosts(scope.tenantId(), scope.branchId(), scope.currency(), List.of(orderId));
    }

    private List<RecordedCost> recordedCosts(UUID tenant, UUID branch, String currency, List<UUID> orderIds) {
        var recorded = db.query("""
            SELECT order_id,kind,currency,amount,reference,notes FROM transport_multimodal_main_costs
            WHERE tenant_id=:tenant AND branch_id=:branch AND order_id IN (:orders)
            """, parameters(tenant, branch).addValue("orders", orderIds),
            (rs, n) -> new RecordedCost(rs.getObject("order_id", UUID.class), Kind.valueOf(rs.getString("kind")), rs.getString("currency"),
                new MainCost(rs.getBigDecimal("amount"), rs.getString("reference"), rs.getString("notes"))));
        if (recorded.stream().anyMatch(cost -> !currency.equals(cost.currency()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Main-leg cost currency does not match the workspace currency");
        }
        return recorded;
    }

    private Summary summary(Scope scope, Shipment shipment, List<RecordedCost> recorded) {
        var tripIds = Stream.of(shipment.inboundTripId(), shipment.outboundTripId()).filter(Objects::nonNull).toList();
        return summary(scope.currency(), shipment, recorded, roadCosts(scope.tenantId(), scope.branchId(), tripIds));
    }

    private Map<UUID,RoadCost> roadCosts(UUID tenant, UUID branch, List<UUID> tripIds) {
        // TRIP contains only the trip share. Including the TRUCK residual would bypass the allocation rules.
        return db.query("""
            SELECT trip_id,sum(amount) FILTER (WHERE kind='ESTIMATE') AS estimate,
                sum(amount) FILTER (WHERE kind='ACTUAL') AS actual
            FROM commercial_cost_facts
            WHERE tenant_id=:tenant AND branch_id=:branch AND bucket='TRIP' AND trip_id IN (:trips)
            GROUP BY trip_id
            """, parameters(tenant, branch).addValue("trips", tripIds),
            (rs, n) -> new RoadCost(rs.getObject("trip_id", UUID.class), rs.getBigDecimal("estimate"), rs.getBigDecimal("actual")))
            .stream().collect(Collectors.toMap(RoadCost::tripId, Function.identity()));
    }

    private static Summary summary(String currency, Shipment shipment, List<RecordedCost> recorded, Map<UUID,RoadCost> roads) {
        var estimate = mainCost(recorded, Kind.ESTIMATE);
        var actual = mainCost(recorded, Kind.ACTUAL);
        var legs = List.of(
            roadLeg(roads, "INBOUND_ROAD", shipment.inboundTripId(), shipment.inboundReference()),
            new Leg("MAIN", shipment.mode(), shipment.bookingReference(), null, amount(estimate), amount(actual)),
            roadLeg(roads, "OUTBOUND_ROAD", shipment.outboundTripId(), shipment.outboundReference()));
        var estimates = legs.stream().map(Leg::estimatedCost).filter(Objects::nonNull).toList();
        var actuals = legs.stream().map(Leg::actualCost).filter(Objects::nonNull).toList();
        return new Summary(shipment.reference(), currency, legs, estimates.stream().reduce(BigDecimal::add).orElse(null),
            actuals.stream().reduce(BigDecimal::add).orElse(null), estimates.size(), actuals.size(), estimate, actual);
    }

    private static Leg roadLeg(Map<UUID,RoadCost> roads, String leg, UUID id, String reference) {
        RoadCost road = id == null ? null : roads.get(id);
        return new Leg(leg, "ROAD", reference, id, road == null ? null : road.estimate(), road == null ? null : road.actual());
    }

    private static MainCost mainCost(List<RecordedCost> recorded, Kind kind) {
        return recorded.stream().filter(cost -> cost.kind() == kind).map(RecordedCost::cost).findFirst().orElse(null);
    }

    private static BigDecimal amount(MainCost cost) {
        return cost == null ? null : cost.amount();
    }

    private static MapSqlParameterSource parameters(UUID tenant, UUID branch) {
        return new MapSqlParameterSource("tenant", tenant).addValue("branch", branch);
    }
}
