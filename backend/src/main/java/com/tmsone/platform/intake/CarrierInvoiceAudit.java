package com.tmsone.platform.intake;

import com.tmsone.platform.commercial.CarrierContractTerms;
import com.tmsone.platform.digital.DigitalAccess.Scope;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class CarrierInvoiceAudit {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private final NamedParameterJdbcTemplate db;
    private final CarrierContractTerms contracts;

    CarrierInvoiceAudit(NamedParameterJdbcTemplate db,CarrierContractTerms contracts) {
        this.db = db;
        this.contracts = contracts;
    }

    Report inspect(Scope scope,UUID relatedId,UUID carrierId,Map<String,String> fields,boolean acknowledged) {
        var checks = new ArrayList<Check>();
        BigDecimal base = amount(fields.get("baseAmount"));
        BigDecimal fuel = amount(fields.get("fuelAmount"));
        BigDecimal net = amount(fields.get("netAmount"));
        if (net != null && net.signum() == 0) net = null;
        Map<String,BigDecimal> accessorials = accessorials(fields.get("accessorials"));
        String invoiceCurrency = clean(fields.get("currency"));
        boolean sharedCurrency = invoiceCurrency != null && scope.currency().equalsIgnoreCase(invoiceCurrency);
        checks.add(new Check("CURRENCY",sharedCurrency ? "MATCH" : invoiceCurrency == null ? "UNVERIFIED" : "MISMATCH",
            null,null,invoiceCurrency));
        if (accessorials == null) checks.add(unverified("ACCESSORIAL_BREAKDOWN",null));
        BigDecimal addition = base != null && fuel != null && accessorials != null
            ? base.add(fuel).add(accessorials.values().stream().reduce(ZERO,BigDecimal::add)) : null;
        checks.add(compare("INVOICE_TOTAL",addition,net,null));

        var parameters = new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch())
            .addValue("related",relatedId).addValue("trip",relatedId).addValue("carrier",carrierId);
        if (carrierId == null) checks.add(unverified("CARRIER_REQUIRED",null));
        else {
            var carrierStatus = db.queryForObject("""
                SELECT status FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch AND id=:carrier
                """,parameters,String.class);
            if (!"ACTIVE".equals(carrierStatus)) checks.add(unverified("CARRIER_INACTIVE",null));
        }
        duplicateCheck(parameters,fields,checks);
        MainLeg leg = relatedId == null ? null : mainLeg(parameters);
        if (leg != null) {
            checks.add(referenceCheck("SHIPMENT_REFERENCE",leg.shipmentReference(),fields.get("shipmentReference")));
            checks.add(referenceCheck("BOOKING_REFERENCE",leg.bookingReference(),fields.get("bookingReference")));
            checks.add(referenceCheck("BOOKING_OPERATOR",leg.operatorName(),carrierId == null ? null : fields.get("carrier")));
            checks.add(evidenceCheck("TERMINAL_RECEIPT",leg.terminalReceipt()));
            checks.add(evidenceCheck("TERMINAL_RELEASE",leg.terminalRelease()));
            checks.add(deliveryCheck(new Pod(leg.shipmentReference(),leg.podSignature(),leg.podCondition())));
            checks.add(compare("LEG_ESTIMATE",leg.estimate(),sharedCurrency ? net : null,null));
            var contract = carrierId == null ? null : contracts.find(scope.tenant(),scope.branch(),carrierId,leg.serviceDate());
            if (contract == null) checks.add(unverified("CONTRACT_MISSING",null));
            else contractChecks(contract,scope.currency(),leg.moneyDecimals(),sharedCurrency,base,fuel,net,accessorials,checks);
            return report("MAIN_LEG",leg.bookingReference(),scope,invoiceCurrency,leg.serviceDate(),contract,checks,false);
        }
        Trip trip = relatedId == null ? null : trip(parameters);
        if (trip == null) {
            checks.add(unverified("TRIP_REQUIRED",null));
            return report("NONE",null,scope,invoiceCurrency,null,null,checks,acknowledged);
        }

        podChecks(parameters,checks);
        boolean awarded = trip.carrierId()!=null && trip.carrierId().equals(carrierId);
        if (carrierId != null && trip.carrierId() != null && !awarded) {
            checks.add(new Check("CARRIER_AWARD","MISMATCH",null,null,trip.reference()));
        }

        var contract = carrierId == null ? null : contracts.find(scope.tenant(),scope.branch(),carrierId,trip.serviceDate());
        if (contract == null) {
            checks.add(unverified("CONTRACT_MISSING",null));
            if (awarded) {
                if (!scope.currency().equals(trip.awardCurrency())) checks.add(unverified("AWARD_CURRENCY",trip.awardCurrency()));
                else checks.add(compare("AWARD_AMOUNT",trip.awardAmount(),sharedCurrency ? net : null,null));
                return report("AWARD",trip.reference(),scope,invoiceCurrency,trip.serviceDate(),null,checks,acknowledged);
            }
            return report("NONE",null,scope,invoiceCurrency,trip.serviceDate(),null,checks,acknowledged);
        }
        contractChecks(contract,scope.currency(),trip.moneyDecimals(),sharedCurrency,base,fuel,net,accessorials,checks);
        return report("CONTRACT",contract.reference(),scope,invoiceCurrency,trip.serviceDate(),contract,checks,acknowledged);
    }

    boolean isMainLeg(Scope scope,UUID orderId) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM transport_multimodal_shipments
                WHERE (tenant_id,branch_id,order_id)=(:tenant,:branch,:orderId))
            """,Map.of("tenant",scope.tenant(),"branch",scope.branch(),"orderId",orderId),Boolean.class));
    }

    boolean hasMainLegBooking(Scope scope,String booking) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM transport_multimodal_shipments
                WHERE (tenant_id,branch_id)=(:tenant,:branch) AND lower(booking_reference)=lower(:booking))
            """,Map.of("tenant",scope.tenant(),"branch",scope.branch(),"booking",booking),Boolean.class));
    }

    private MainLeg mainLeg(MapSqlParameterSource parameters) {
        return db.query("""
            SELECT o.reference,m.booking_reference,m.operator_name,owner.money_decimals,
                coalesce(e.service_date,m.planned_departure_at::date) AS service_date,
                e.terminal_receipt,e.terminal_release,p.signature,p.condition,c.amount AS estimate
            FROM transport_multimodal_shipments m
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(m.tenant_id,m.branch_id,m.order_id)
            JOIN tenants owner ON owner.id=m.tenant_id
            LEFT JOIN LATERAL (
                SELECT max(occurred_at::date) FILTER (WHERE action='DEPART_MAIN') AS service_date,
                    max(evidence_reference) FILTER (WHERE action='HANDOFF_TO_MAIN') AS terminal_receipt,
                    max(evidence_reference) FILTER (WHERE action='HANDOFF_TO_ROAD') AS terminal_release
                FROM transport_multimodal_milestones e
                WHERE (e.tenant_id,e.branch_id,e.order_id)=(m.tenant_id,m.branch_id,m.order_id)
            ) e ON true
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)
                =(m.tenant_id,m.branch_id,m.outbound_trip_id,m.order_id)
            LEFT JOIN transport_multimodal_main_costs c ON (c.tenant_id,c.branch_id,c.order_id)
                =(m.tenant_id,m.branch_id,m.order_id) AND c.kind='ESTIMATE' AND c.currency=owner.currency
            WHERE (m.tenant_id,m.branch_id,m.order_id)=(:tenant,:branch,:related) AND o.status<>'CANCELLED'
            """,parameters,(row,n) -> new MainLeg(row.getString("reference"),row.getString("booking_reference"),
                row.getString("operator_name"),row.getObject("service_date",LocalDate.class),row.getInt("money_decimals"),
                row.getString("terminal_receipt"),row.getString("terminal_release"),row.getString("signature"),
                row.getString("condition"),row.getBigDecimal("estimate"))).stream().findFirst().orElse(null);
    }

    private static void contractChecks(CarrierContractTerms.Term contract,String currency,int moneyDecimals,boolean sharedCurrency,
            BigDecimal base,BigDecimal fuel,BigDecimal net,Map<String,BigDecimal> accessorials,List<Check> checks) {
        if (!currency.equals(contract.currency())) {
            checks.add(unverified("CONTRACT_CURRENCY",contract.currency()));
            return;
        }
        var expectedBase = contract.baseAmount();
        var expectedFuel = expectedBase.multiply(contract.fuelPercent()).movePointLeft(2)
            .setScale(Math.min(moneyDecimals,2),RoundingMode.HALF_UP);
        checks.add(compare("BASE_AMOUNT",expectedBase,sharedCurrency ? base : null,null));
        checks.add(compare("FUEL_AMOUNT",expectedFuel,sharedCurrency ? fuel : null,null));
        if (accessorials == null) {
            checks.add(compare("NET_AMOUNT",null,net,null));
            return;
        }
        var scheduled = new TreeMap<String,BigDecimal>();
        for (var charge : contract.accessorials()) scheduled.put(charge.code(),charge.amount());
        BigDecimal expectedNet = expectedBase.add(expectedFuel);
        for (var line : accessorials.entrySet()) {
            BigDecimal allowed = scheduled.get(line.getKey());
            if (allowed == null) {
                checks.add(new Check("ACCESSORIAL","MISMATCH",ZERO,line.getValue(),line.getKey()));
            } else {
                checks.add(compare("ACCESSORIAL",allowed,sharedCurrency ? line.getValue() : null,line.getKey()));
                expectedNet = expectedNet.add(allowed);
            }
        }
        checks.add(compare("NET_AMOUNT",expectedNet,sharedCurrency ? net : null,null));
    }

    private Trip trip(MapSqlParameterSource parameters) {
        return db.query("""
            SELECT t.reference,a.carrier_id,a.amount,a.currency,owner.money_decimals,
                coalesce((SELECT max(p.delivered_at)::date FROM transport_pods p
                    WHERE (p.tenant_id,p.branch_id,p.trip_id)=(t.tenant_id,t.branch_id,t.id)),
                    t.planned_dispatch_at::date,(t.updated_at AT TIME ZONE b.timezone)::date) AS service_date
            FROM transport_trips t JOIN branches b ON (b.tenant_id,b.id)=(t.tenant_id,t.branch_id)
            JOIN tenants owner ON owner.id=t.tenant_id
            LEFT JOIN digital_carrier_awards a ON (a.tenant_id,a.branch_id,a.trip_id)=(t.tenant_id,t.branch_id,t.id)
                AND a.status='AWARDED'
            WHERE (t.tenant_id,t.branch_id,t.id)=(:tenant,:branch,:trip) AND t.status IN ('DELIVERED','CLOSED')
            """,parameters,(row,n) -> new Trip(row.getString("reference"),row.getObject("carrier_id",UUID.class),
                row.getBigDecimal("amount"),row.getString("currency"),row.getObject("service_date",LocalDate.class),
                row.getInt("money_decimals")))
            .stream().findFirst().orElse(null);
    }

    private void podChecks(MapSqlParameterSource parameters,List<Check> checks) {
        List<Pod> orders = db.query("""
            SELECT o.reference, p.signature, p.condition
            FROM transport_trip_orders x
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(x.tenant_id,x.branch_id,x.order_id)
            LEFT JOIN transport_pods p
                ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(x.tenant_id,x.branch_id,x.trip_id,x.order_id)
            WHERE (x.tenant_id,x.branch_id,x.trip_id)=(:tenant,:branch,:trip) AND o.status<>'CANCELLED'
                AND NOT EXISTS (SELECT 1 FROM transport_order_handoffs h
                    WHERE (h.tenant_id,h.branch_id,h.source_trip_id,h.order_id)=(x.tenant_id,x.branch_id,x.trip_id,x.order_id)
                    AND h.kind IN ('SECONDARY','LAST_MILE') AND p.id IS NULL)
            ORDER BY o.reference
            """,parameters,(row,n) -> new Pod(row.getString("reference"),row.getString("signature"),row.getString("condition")));
        if (orders.isEmpty()) checks.add(unverified("POD_REQUIRED",null));
        for (var order : orders) checks.add(deliveryCheck(order));
    }

    private static Check deliveryCheck(Pod order) {
        String code = switch (order.signature() == null ? "" : order.signature()) {
            case "" -> "POD_MISSING";
            case "RECEIVER_SIGNED" -> "GOOD".equals(order.condition()) ? "POD" : "POD_EXCEPTION";
            default -> "POD_UNSIGNED";
        };
        return new Check(code,"POD".equals(code) ? "MATCH" : "MISMATCH",null,null,order.reference());
    }

    private static Check referenceCheck(String code,String expected,String input) {
        String actual = clean(input);
        String result = actual == null ? "UNVERIFIED" : actual.equalsIgnoreCase(expected) ? "MATCH" : "MISMATCH";
        return new Check(code,result,null,null,expected);
    }

    private static Check evidenceCheck(String code,String reference) {
        return new Check(code,reference == null ? "UNVERIFIED" : "MATCH",null,null,reference);
    }

    private void duplicateCheck(MapSqlParameterSource parameters,Map<String,String> fields,List<Check> checks) {
        String reference = clean(fields.get("reference"));
        String carrier = clean(fields.get("carrier"));
        if (reference == null || carrier == null) return;
        var settlement = db.query("""
            SELECT reference FROM commercial_settlements
            WHERE (tenant_id,branch_id)=(:tenant,:branch) AND payee_type='CARRIER' AND status<>'VOID'
                AND lower(btrim(source_reference))=lower(:source)
                AND (carrier_id=:carrier OR (carrier_id IS NULL AND lower(btrim(payee_name))=lower(:name)))
            ORDER BY created_at DESC,id LIMIT 1
            """,parameters.addValue("source",reference).addValue("name",carrier),(row,n) -> row.getString("reference"));
        if (!settlement.isEmpty()) checks.add(new Check("DUPLICATE_INVOICE","MISMATCH",null,null,settlement.getFirst()));
    }

    static void normalizeAccessorials(Map<String,String> fields) {
        Map<String,BigDecimal> charges = accessorials(fields.get("accessorials"));
        if (charges == null) fields.remove("accessorials");
        else fields.put("accessorials",JSON.writeValueAsString(charges));
    }

    private static Map<String,BigDecimal> accessorials(String text) {
        if (clean(text) == null) return null;
        JsonNode parsed;
        try {
            parsed = JSON.readTree(text);
        } catch (RuntimeException invalid) {
            throw invalidAccessorials();
        }
        if (parsed == null || !parsed.isObject() || parsed.size() > 40) throw invalidAccessorials();
        var values = new TreeMap<String,BigDecimal>();
        for (var property : parsed.properties()) {
            String code = property.getKey().strip().toUpperCase(Locale.ROOT);
            JsonNode input = property.getValue();
            BigDecimal value = input.isTextual() || input.isNumber() ? amount(input.asString()) : null;
            if (!code.matches("[A-Z0-9][A-Z0-9_.-]{0,39}") || value == null || values.putIfAbsent(code,value) != null) {
                throw invalidAccessorials();
            }
        }
        return values;
    }

    private static BigDecimal amount(String raw) {
        if (clean(raw) == null) return null;
        String number = DocumentIntakeFields.digits(raw.strip());
        if (!number.matches("[0-9]{1,10}(?:\\.[0-9]{1,2})?")) return null;
        return new BigDecimal(number);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException invalidAccessorials() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter up to 40 unique accessorial codes with valid invoice amounts.");
    }

    private static Check compare(String code,BigDecimal expected,BigDecimal invoiced,String reference) {
        String status = expected == null || invoiced == null ? "UNVERIFIED" : expected.compareTo(invoiced) == 0 ? "MATCH" : "MISMATCH";
        return new Check(code,status,expected,invoiced,reference);
    }

    private static Check unverified(String code,String reference) {
        return new Check(code,"UNVERIFIED",null,null,reference);
    }

    private static Report report(String source,String reference,Scope scope,String invoiceCurrency,LocalDate date,
            CarrierContractTerms.Term contract,List<Check> checks,boolean acknowledged) {
        boolean clean = checks.stream().allMatch(check -> "MATCH".equals(check.status()));
        UUID contractId = contract == null ? null : contract.id();
        Integer contractVersion = contract == null ? null : contract.version();
        try {
            byte[] snapshot = JSON.writeValueAsBytes(new Snapshot(
                source,reference,scope.currency(),invoiceCurrency,date,contractId,contractVersion,checks));
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(snapshot));
            return new Report(clean ? "MATCHED" : "REVIEW_REQUIRED",source,reference,scope.currency(),invoiceCurrency,
                date,List.copyOf(checks),!clean && acknowledged,fingerprint,contractId,contractVersion);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    record Report(String status,String source,String reference,String currency,String invoiceCurrency,LocalDate serviceDate,
                  List<Check> checks,boolean acknowledged,String fingerprint,UUID contractId,Integer contractVersion) {}
    record Check(String code,String status,BigDecimal expected,BigDecimal invoiced,String reference) {}
    private record Snapshot(String source,String reference,String currency,String invoiceCurrency,LocalDate serviceDate,
                            UUID contractId,Integer contractVersion,List<Check> checks) {}
    private record Trip(String reference,UUID carrierId,BigDecimal awardAmount,String awardCurrency,LocalDate serviceDate,int moneyDecimals) {}
    private record MainLeg(String shipmentReference,String bookingReference,String operatorName,LocalDate serviceDate,
                           int moneyDecimals,String terminalReceipt,String terminalRelease,String podSignature,
                           String podCondition,BigDecimal estimate) {}
    private record Pod(String reference,String signature,String condition) {}
}
