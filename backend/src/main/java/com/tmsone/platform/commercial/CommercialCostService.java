package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialCostModels.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CommercialCostService {
    private static final RowMapper<Trip> TRIP = (rs, n) -> new Trip(rs.getObject("id", UUID.class), rs.getString("reference"),
        rs.getObject("vehicle_id", UUID.class), rs.getString("vehicle_code"), rs.getObject("service_on", LocalDate.class),
        rs.getString("status"), rs.getObject("trailer_id", UUID.class));

    private static final RowMapper<ManualActual> MANUAL_ACTUAL = (rs, n) -> new ManualActual(rs.getObject("id", UUID.class),
        rs.getObject("trip_id", UUID.class), rs.getObject("vehicle_id", UUID.class), rs.getString("category"),
        rs.getObject("incurred_on", LocalDate.class), rs.getBigDecimal("amount"), rs.getString("reference"),
        rs.getString("notes"), rs.getObject("reversal_of", UUID.class),rs.getString("expense_code"));

    private static final String TRIPS = """
        SELECT t.id,t.reference,t.vehicle_id,t.trailer_id,v.code AS vehicle_code,t.status,
               COALESCE(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE b.timezone)::date) AS service_on
        FROM transport_trips t
        JOIN branches b ON (b.tenant_id,b.id)=(t.tenant_id,t.branch_id)
        LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
        WHERE t.tenant_id=? AND t.branch_id=?
        """;

    private static final String VEHICLES = """
        SELECT id,code,name,kind FROM transport_resources
        WHERE tenant_id=? AND branch_id=? AND kind IN ('VEHICLE','TRAILER')
        """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final CommercialMasterCodes codes;

    CommercialCostService(JdbcTemplate jdbc, NamedParameterJdbcTemplate named,CommercialMasterCodes codes) {
        this.jdbc = jdbc;
        this.named = named;
        this.codes = codes;
    }

    Scope scope(UUID tenant, UUID branch, UUID actor) {
        return jdbc.queryForObject("""
            SELECT t.currency,b.timezone FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=? AND b.id=?
            """, (rs, n) -> new Scope(tenant, branch, actor, rs.getString("currency"),
                ZoneId.of(rs.getString("timezone"))), tenant, branch);
    }

    Context context(Scope scope) {
        var categories = jdbc.queryForList("SELECT category FROM commercial_cost_categories ORDER BY sequence", String.class);
        var trips = jdbc.query(TRIPS + " AND t.status<>'CANCELLED' ORDER BY service_on DESC,t.reference DESC",
            TRIP, scope.tenantId(), scope.branchId());
        var vehicles = jdbc.query(VEHICLES + " ORDER BY kind,code", (rs, n) -> new Vehicle(rs.getObject("id", UUID.class),
            rs.getString("code"), rs.getString("name"), rs.getString("kind")), scope.tenantId(), scope.branchId());
        return new Context(scope.currency(), scope.today(), categories, trips, vehicles,codes.expenses(scope.tenantId(),scope.branchId()));
    }

    List<CostFact> ledger(Scope scope, LocalDate from, LocalDate to, UUID tripId, UUID vehicleId) {
        boolean lifetime = tripId != null && from == null && to == null;
        LocalDate end = lifetime ? null : to == null ? scope.today() : to;
        LocalDate start = lifetime ? null : from == null ? end.minusDays(29) : from;
        if (!lifetime && (end.isBefore(start) || end.isAfter(start.plusYears(2)))) {
            throw invalid("Choose a date range of at most two years");
        }
        if (tripId != null) trip(scope, tripId, false);
        if (vehicleId != null) requireVehicle(scope, vehicleId);
        var parameters = new MapSqlParameterSource("tenant", scope.tenantId()).addValue("branch", scope.branchId())
            .addValue("from", start).addValue("to", end).addValue("trip", tripId).addValue("vehicle", vehicleId);
        return named.query("""
            SELECT f.*,t.reference AS trip_reference,v.code AS vehicle_code
            FROM commercial_cost_facts f
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.trip_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch
              AND (CAST(:from AS date) IS NULL OR f.incurred_on>=CAST(:from AS date))
              AND (CAST(:to AS date) IS NULL OR f.incurred_on<=CAST(:to AS date))
              AND (CAST(:trip AS uuid) IS NULL OR f.trip_id=CAST(:trip AS uuid))
              AND (CAST(:vehicle AS uuid) IS NULL OR f.vehicle_id=CAST(:vehicle AS uuid))
            ORDER BY f.incurred_on DESC,t.reference,f.category,f.kind,f.source_type,f.source_id,f.bucket
            """, parameters, (rs, n) -> new CostFact(rs.getObject("source_id", UUID.class), rs.getString("source_type"),
                rs.getObject("trip_id", UUID.class), rs.getString("trip_reference"), rs.getObject("vehicle_id", UUID.class),
                rs.getString("vehicle_code"), rs.getString("category"), rs.getObject("incurred_on", LocalDate.class),
                rs.getBigDecimal("amount"), rs.getString("kind"), rs.getString("bucket"), rs.getString("method"),
                rs.getString("reference"), rs.getString("notes"), rs.getBoolean("reversible")));
    }

    @Transactional
    public ManualActual postActual(Scope scope, ActualInput input) {
        if (input.tripId() == null && input.vehicleId() == null) throw invalid("Select a trip or vehicle");
        if (input.incurredOn().isAfter(scope.today())) throw invalid("Use the date the cost was incurred");
        String category = input.expenseCode()==null ? input.category()
            : codes.expenseCategory(scope.tenantId(),scope.branchId(),input.expenseCode());
        if (category==null) throw invalid("Select an expense code or cost category");
        if (input.category()!=null && !input.category().equals(category)) throw invalid("The expense code and cost category differ");
        Trip trip = input.tripId() == null ? null : trip(scope, input.tripId(), true);
        UUID vehicleId = input.vehicleId();
        if (trip != null && vehicleId != null && !vehicleId.equals(trip.vehicleId()) && !vehicleId.equals(trip.trailerId())) {
            throw invalid("Select an asset assigned to the selected trip");
        }
        if (vehicleId != null) requireVehicle(scope, vehicleId);
        String reference = input.reference().strip();
        var matchingSources = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM commercial_cost_sources
                WHERE tenant_id=? AND branch_id=? AND kind='ACTUAL' AND category=? AND incurred_on=?
                  AND source_type NOT IN ('MANUAL_COST','MANUAL_REVERSAL') AND lower(reference)=lower(?)
                  AND (trip_id=CAST(? AS uuid) OR vehicle_id=CAST(? AS uuid))
            )
            """, Boolean.class, scope.tenantId(), scope.branchId(), category, input.incurredOn(), reference,
            input.tripId(), vehicleId == null && trip != null ? trip.vehicleId() : vehicleId);
        if (Boolean.TRUE.equals(matchingSources)) {
            throw conflict("The selected trip or vehicle already has this cost from a linked source");
        }
        var created = jdbc.query("""
            INSERT INTO commercial_cost_actuals(tenant_id,branch_id,trip_id,vehicle_id,category,incurred_on,amount,reference,notes,posted_by,expense_code)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT DO NOTHING RETURNING *
            """, MANUAL_ACTUAL, scope.tenantId(), scope.branchId(), input.tripId(), vehicleId, category,
            input.incurredOn(), input.amount(), reference, clean(input.notes()), scope.actor(), input.expenseCode());
        if (created.isEmpty()) throw conflict("This cost category and reference have already been recorded in this branch");
        var actual = created.getFirst();
        audit(scope, "commercial.cost.posted", "commercial_cost_actual", actual.id().toString(),
            category, input.amount().toPlainString());
        return actual;
    }

    @Transactional
    public ManualActual reverse(Scope scope, UUID id, ReversalInput input) {
        var records = jdbc.query("""
            SELECT * FROM commercial_cost_actuals WHERE tenant_id=? AND branch_id=? AND id=? FOR UPDATE
            """, MANUAL_ACTUAL, scope.tenantId(), scope.branchId(), id);
        if (records.isEmpty()) throw missing("Manual cost");
        ManualActual original = records.getFirst();
        if (original.reversalOf() != null) throw conflict("A reversal cannot be reversed");
        var reversed = jdbc.query("""
            INSERT INTO commercial_cost_actuals(tenant_id,branch_id,trip_id,vehicle_id,category,incurred_on,amount,reference,notes,reversal_of,posted_by,expense_code)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT DO NOTHING RETURNING *
            """, MANUAL_ACTUAL, scope.tenantId(), scope.branchId(), original.tripId(), original.vehicleId(), original.category(),
            original.incurredOn(), original.amount().negate(), original.reference(), input.reason().strip(), id, scope.actor(), original.expenseCode());
        if (reversed.isEmpty()) throw conflict("This cost has already been reversed");
        var reversal = reversed.getFirst();
        audit(scope, "commercial.cost.reversed", "commercial_cost_actual", reversal.id().toString(),
            original.id().toString(), original.amount().negate().toPlainString());
        return reversal;
    }

    @Transactional
    public Estimate saveEstimate(Scope scope, EstimateInput input) {
        trip(scope, input.tripId(), true);
        String notes = clean(input.notes());
        jdbc.update("""
            INSERT INTO commercial_cost_estimates(tenant_id,branch_id,trip_id,category,amount,notes,updated_by)
            VALUES(?,?,?,?,?,?,?)
            ON CONFLICT (tenant_id,branch_id,trip_id,category)
            DO UPDATE SET amount=EXCLUDED.amount,notes=EXCLUDED.notes,updated_by=EXCLUDED.updated_by,updated_at=now()
            """, scope.tenantId(), scope.branchId(), input.tripId(), input.category(), input.amount(), notes, scope.actor());
        audit(scope, "commercial.estimate.saved", "transport_trip", input.tripId().toString(), input.category(), input.amount().toPlainString());
        return new Estimate(input.tripId(), input.category(), input.amount(), notes);
    }

    RuleSet rules(Scope scope) {
        return new RuleSet(jdbc.query("""
            SELECT c.category,COALESCE(r.mode,c.default_mode) AS mode,COALESCE(r.trip_share,c.default_trip_share) AS trip_share,
                   COALESCE(r.unlinked_basis,'NONE') AS unlinked_basis
            FROM commercial_cost_categories c
            LEFT JOIN commercial_cost_rules r ON r.tenant_id=? AND r.branch_id=? AND r.category=c.category
            ORDER BY c.sequence
            """, (rs, n) -> new Rule(rs.getString("category"), rs.getString("mode"), rs.getBigDecimal("trip_share"),
                rs.getString("unlinked_basis")), scope.tenantId(), scope.branchId()));
    }

    @Transactional
    public RuleSet saveRules(Scope scope, RuleSet input) {
        var categories = new HashSet<String>();
        for (Rule rule : input.rules()) {
            if (!categories.add(rule.category())) throw invalid("Supply one rule per cost category");
            boolean valid = switch (rule.mode()) {
                case "TRIP_ONLY" -> rule.tripShare().compareTo(BigDecimal.valueOf(100)) == 0;
                case "TRUCK_ONLY" -> rule.tripShare().signum() == 0 && "NONE".equals(rule.unlinkedBasis());
                case "SPLIT" -> rule.tripShare().signum() > 0 && rule.tripShare().compareTo(BigDecimal.valueOf(100)) < 0;
                default -> false;
            };
            if (!valid) throw invalid("Check the trip share and allocation method for " + rule.category());
        }
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE", UUID.class,
            scope.tenantId(), scope.branchId());
        var current = rules(scope).rules();
        for (Rule rule : input.rules().stream().sorted(Comparator.comparing(Rule::category)).toList()) {
            var previous = current.stream().filter(saved -> saved.category().equals(rule.category())).findFirst().orElseThrow();
            if (previous.mode().equals(rule.mode()) && previous.tripShare().compareTo(rule.tripShare()) == 0
                    && previous.unlinkedBasis().equals(rule.unlinkedBasis())) continue;
            jdbc.update("""
                INSERT INTO commercial_cost_rules(tenant_id,branch_id,category,mode,trip_share,unlinked_basis,updated_by)
                VALUES (?,?,?,?,?,?,?)
                ON CONFLICT (tenant_id,branch_id,category) DO UPDATE SET mode=EXCLUDED.mode,trip_share=EXCLUDED.trip_share,
                    unlinked_basis=EXCLUDED.unlinked_basis,updated_by=EXCLUDED.updated_by,updated_at=now()
                """, scope.tenantId(), scope.branchId(), rule.category(), rule.mode(), rule.tripShare(), rule.unlinkedBasis(), scope.actor());
            jdbc.update("""
                INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
                VALUES(?,?,'commercial.allocation.changed','commercial_cost_rule',?,jsonb_build_object(
                    'branchId', CAST(? AS uuid), 'previousMode',CAST(? AS text),'previousTripShare',CAST(? AS numeric),
                    'previousBasis',CAST(? AS text),'mode',CAST(? AS text),'tripShare',CAST(? AS numeric),'basis',CAST(? AS text)))
                """, scope.tenantId(), scope.actor(), rule.category(), scope.branchId(), previous.mode(), previous.tripShare(),
                previous.unlinkedBasis(), rule.mode(), rule.tripShare(), rule.unlinkedBasis());
        }
        return rules(scope);
    }

    private Trip trip(Scope scope, UUID id, boolean forWrite) {
        var rows = jdbc.query(TRIPS + " AND t.id=?" + (forWrite ? " FOR UPDATE OF t" : ""),
            TRIP, scope.tenantId(), scope.branchId(), id);
        if (rows.isEmpty()) throw missing("Trip");
        Trip trip = rows.getFirst();
        if (forWrite && "CANCELLED".equals(trip.status())) throw conflict("Select a trip that is still in scope for costing");
        return trip;
    }

    private void requireVehicle(Scope scope, UUID id) {
        if (jdbc.query(VEHICLES + " AND id=?", (rs, n) -> rs.getObject("id", UUID.class),
                scope.tenantId(), scope.branchId(), id).isEmpty()) throw missing("Vehicle");
    }

    private void audit(Scope scope, String event, String entityType, String entityId, String tag, String amount) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,?,?,jsonb_build_object('branchId',CAST(? AS uuid),'reference',CAST(? AS text),'amount',CAST(? AS numeric)))
            """, scope.tenantId(), scope.actor(), event, entityType, entityId, scope.branchId(), tag, amount);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException missing(String entity) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, entity + " was not found in this branch");
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
