package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialRateStore.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class CommercialRatePricing {
    private static final BigDecimal MAX_TOTAL = new BigDecimal("99999999999999.99");
    private final JdbcTemplate jdbc;
    private final CommercialRateStore store;

    CommercialRatePricing(JdbcTemplate jdbc, CommercialRateStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    CommercialRateQuote preview(Scope scope, CommercialRateInputs.QuoteInput input) {
        if (input.orderId() != null) {
            Order order = store.order(scope, input.orderId());
            boolean finalProof = order.deliveryCondition() != null;
            boolean full = !finalProof || (order.deliveredQuantity() == null && "GOOD".equals(order.deliveryCondition()))
                || (order.deliveredQuantity() != null && order.deliveredQuantity().compareTo(order.quantity()) >= 0);
            BigDecimal verified = full ? order.quantity() : order.deliveredQuantity();
            BigDecimal pallets = valueOr(input.pallets(), "PALLET".equalsIgnoreCase(order.unit()) ? verified : null);
            BigDecimal tonnes = valueOr(input.tonnes(), "TONNE".equalsIgnoreCase(order.unit()) ? verified : (full ? order.tonnes() : null));
            return price(scope, new Request(order.customer(), order.origin(), order.destination(), order.equipment(),
                order.serviceType(), order.pickup().toLocalDate(), valueOr(input.distanceKm(), order.distanceKm()),
                tonnes, pallets, valueOr(input.chargeDays(), days(order)), order.orderRate(), finalProof && !full,
                order.laneId(),order.originZoneId(),order.destinationZoneId(),order.tonnes()));
        }
        store.customer(scope, input.customerId());
        boolean lane=input.laneId()!=null;
        boolean zones=input.originZoneId()!=null && input.destinationZoneId()!=null;
        String origin=CommercialRatesService.clean(input.origin()),destination=CommercialRatesService.clean(input.destination());
        if (input.serviceDate()==null || (input.originZoneId()==null)!=(input.destinationZoneId()==null) || (lane&&zones)
                || (!lane&&!zones&&(origin==null||destination==null))) throw invalid("Enter a service date and choose a lane, zone pair or both route locations");
        return price(scope, new Request(input.customerId(),origin,destination,input.equipment(),
            input.serviceType(),input.serviceDate(),input.distanceKm(),input.tonnes(),input.pallets(),input.chargeDays(),null,false,
            input.laneId(),input.originZoneId(),input.destinationZoneId(),input.tonnes()));
    }

    private CommercialRateQuote price(Scope scope, Request input) {
        var candidates = jdbc.query(RATE_SELECT + """
            AND c.customer_id=?
            AND ((r.lane_id IS NOT NULL AND r.lane_id=CAST(? AS uuid))
                OR (r.origin_zone_id IS NOT NULL AND r.origin_zone_id=CAST(? AS uuid) AND r.destination_zone_id=CAST(? AS uuid))
                OR (r.lane_id IS NULL AND r.origin_zone_id IS NULL AND lower(r.origin)=lower(?) AND lower(r.destination)=lower(?)))
            AND (r.minimum_tonnes IS NULL OR r.minimum_tonnes<=CAST(? AS numeric))
            AND (r.below_tonnes IS NULL OR r.below_tonnes>CAST(? AS numeric))
            AND (r.equipment IS NULL OR r.equipment=?) AND (r.service_type IS NULL OR r.service_type=?)
            AND r.status='ACTIVE' AND r.currency=? AND r.effective_from<=?
            AND (r.effective_to IS NULL OR r.effective_to>=?)
            ORDER BY CASE WHEN r.lane_id IS NOT NULL THEN 3 WHEN r.origin_zone_id IS NULL THEN 2 ELSE 1 END DESC,
                ((r.equipment IS NOT NULL)::int+(r.service_type IS NOT NULL)::int) DESC,
                (r.minimum_tonnes IS NOT NULL OR r.below_tonnes IS NOT NULL) DESC,
                r.effective_from DESC, (r.equipment IS NOT NULL) DESC, r.created_at DESC, r.version_no DESC,r.id
            LIMIT 1
            """, RATE_ROW, scope.tenant(), scope.branch(), input.customer(),input.laneId(),input.originZoneId(),input.destinationZoneId(),
            input.origin(),input.destination(),input.slabWeight(),input.slabWeight(),
            input.equipment(), input.service(), scope.currency(), input.serviceDate(), input.serviceDate());
        if (candidates.isEmpty()) return fallback(scope, input, "NO_RATE");
        Rate rate = candidates.getFirst();
        BigDecimal quantity = switch (rate.basis()) {
            case "PER_KM", "MIXED_TARIFF" -> input.distance();
            case "PER_TONNE" -> input.tonnes();
            case "PER_PALLET" -> input.pallets();
            case "PER_DAY" -> input.days();
            default -> BigDecimal.ONE;
        };
        boolean quantityTariff = "PER_TONNE".equals(rate.basis()) || "PER_PALLET".equals(rate.basis());
        if (input.partialSupply() && quantityTariff && (quantity == null || quantity.signum() == 0)) {
            String warning = quantity == null ? "DELIVERED_QUANTITY_REQUIRED" : "NO_DELIVERED_QUANTITY";
            return new CommercialRateQuote(rate.contractId(),rate.id(),scope.currency(),rate.basis(),BigDecimal.ONE,BigDecimal.ZERO,
                BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,"CONTRACT_RATE",List.of(),warning);
        }
        if (quantity == null || quantity.signum() <= 0) return fallback(scope, input, switch (rate.basis()) {
            case "PER_KM", "MIXED_TARIFF" -> "DISTANCE_REQUIRED";
            case "PER_TONNE" -> "WEIGHT_REQUIRED";
            case "PER_PALLET" -> "PALLETS_REQUIRED";
            default -> "DAYS_REQUIRED";
        });
        BigDecimal charge = "MIXED_TARIFF".equals(rate.basis())
            ? rate.unitRate().add(quantity.multiply(rate.variableKmRate())) : quantity.multiply(rate.unitRate());
        BigDecimal base = round(scope, charge.max(rate.minimumCharge()));
        BigDecimal fuel = round(scope, base.multiply(rate.fuelSurchargePct()).movePointLeft(2));
        List<CommercialRateCharge> charges = store.charges(scope, rate.id()).stream()
            .map(item -> new CommercialRateCharge(item.code(),round(scope,item.amount()))).toList();
        BigDecimal accessorial = round(scope, charges.stream().map(CommercialRateCharge::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal total = base.add(fuel).add(accessorial);
        if (total.compareTo(MAX_TOTAL) > 0) throw invalid("Calculated amount exceeds the billing amount limit");
        return new CommercialRateQuote(rate.contractId(),rate.id(),scope.currency(),rate.basis(),quantity,rate.unitRate(),
            base,fuel,accessorial,total,"CONTRACT_RATE",charges,null);
    }

    private static CommercialRateQuote fallback(Scope scope, Request request, String warning) {
        boolean order = request.fallback() != null;
        BigDecimal base = round(scope, valueOr(request.fallback(), BigDecimal.ZERO));
        BigDecimal zero = round(scope, BigDecimal.ZERO);
        return new CommercialRateQuote(null,null,scope.currency(),order ? "PER_TRIP" : null,BigDecimal.ONE,base,base,
            zero,zero,base,order ? "ORDER_RATE" : "UNPRICED",List.of(),warning);
    }

    private static BigDecimal round(Scope scope, BigDecimal amount) {
        return amount.setScale(Math.min(scope.decimals(),2), RoundingMode.HALF_UP);
    }

    private static BigDecimal valueOr(BigDecimal value, BigDecimal fallback) { return value == null ? fallback : value; }

    private static BigDecimal days(Order order) {
        if (order.delivery() == null) return null;
        Duration duration = Duration.between(order.pickup(),order.delivery());
        BigDecimal seconds = BigDecimal.valueOf(duration.getSeconds()).add(BigDecimal.valueOf(duration.getNano(),9));
        return seconds.divide(BigDecimal.valueOf(86400),0,RoundingMode.CEILING).max(BigDecimal.ONE);
    }

    private record Request(java.util.UUID customer, String origin, String destination, String equipment, String service,
                           LocalDate serviceDate, BigDecimal distance, BigDecimal tonnes, BigDecimal pallets,
                           BigDecimal days, BigDecimal fallback, boolean partialSupply,java.util.UUID laneId,
                           java.util.UUID originZoneId,java.util.UUID destinationZoneId,BigDecimal slabWeight) { }
}
