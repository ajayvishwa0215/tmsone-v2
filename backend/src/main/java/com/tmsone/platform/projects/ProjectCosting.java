package com.tmsone.platform.projects;

import static com.tmsone.platform.projects.ProjectService.invalid;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ProjectCosting {
    private ProjectCosting() { }

    record Inputs(int decimals, BigDecimal distanceKm, BigDecimal costDistanceKm, int trips, BigDecimal days,
        List<ProjectInputs.Material> materials, ProjectInputs.CostRates costRates, List<ProjectInputs.CommissionRate> commissionRates,
        BigDecimal allowance, BigDecimal overtime, BigDecimal extraCommission, BigDecimal extraHelperCommission,
        BigDecimal externalCost, BigDecimal advanceAmount, BigDecimal orderRate, BigDecimal orderQuantity, String orderUnit) { }

    record MaterialTotal(UUID materialLineId, BigDecimal pricingQuantity, BigDecimal buyingTotal, BigDecimal sellingTotal) { }
    record CostLine(String category, BigDecimal rate, BigDecimal quantity, BigDecimal amount) { }
    record CommissionLine(String category, String basis, BigDecimal rate, BigDecimal amount) { }

    record Totals(BigDecimal sellingTotal, BigDecimal buyingTotal, BigDecimal distanceCost, BigDecimal commissionCost,
        BigDecimal externalCost, BigDecimal crewAdjustments, BigDecimal totalCost, BigDecimal profit, BigDecimal quantity,
        Map<String, BigDecimal> quantityByUnit, BigDecimal settlementBalance, List<MaterialTotal> materialTotals,
        List<CostLine> costLines, List<CommissionLine> commissionLines) { }

    static Totals calculate(Inputs input) {
        BigDecimal sale = money(input.materials().isEmpty() ? input.orderRate() : null, input.decimals());
        BigDecimal purchase = money(null, input.decimals());
        Map<String, BigDecimal> quantities = new LinkedHashMap<>();
        List<MaterialTotal> materials = new ArrayList<>();
        for (var material : input.materials()) {
            BigDecimal factor = pricingQuantity(material, input);
            BigDecimal sell = money(zero(material.sellUnitPrice()).multiply(factor), input.decimals());
            BigDecimal buy = money(zero(material.buyUnitPrice()).multiply(factor), input.decimals());
            for (var charge : material.charges()) {
                BigDecimal quantity = charge.quantity() == null ? BigDecimal.ONE : charge.quantity();
                sell = sell.add(money(zero(charge.sellUnitPrice()).multiply(quantity), input.decimals()));
                buy = buy.add(money(zero(charge.buyUnitPrice()).multiply(quantity), input.decimals()));
            }
            materials.add(new MaterialTotal(material.id(), factor, buy, sell));
            sale = sale.add(sell);
            purchase = purchase.add(buy);
            quantities.merge(material.unit(), material.quantity(), BigDecimal::add);
        }
        if (quantities.isEmpty() && input.orderUnit() != null && input.orderQuantity() != null) {
            quantities.put(input.orderUnit(), input.orderQuantity());
        }

        var rates = input.costRates();
        var costs = List.of(km("SALARY", rates.salary(), input), km("FUEL", rates.fuel(), input),
            km("VEHICLE", rates.vehicle(), input), km("TRAILER", rates.trailer(), input), km("OTHER", rates.other(), input));
        BigDecimal distanceCost = costs.stream().map(CostLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<CommissionLine> commissions = new ArrayList<>();
        BigDecimal commissionCost = money(null, input.decimals());
        BigDecimal crewCommission = money(null, input.decimals());
        for (var rule : input.commissionRates()) {
            BigDecimal factor = switch (rule.basis()) {
                case "FIXED" -> BigDecimal.ONE;
                case "PER_KM" -> input.costDistanceKm();
                case "PER_TRIP" -> BigDecimal.valueOf(input.trips());
                case "PERCENT_OF_REVENUE" -> sale.movePointLeft(2);
                default -> throw invalid("Select a supported commission basis");
            };
            BigDecimal amount = money(rule.rate().multiply(factor), input.decimals());
            commissions.add(new CommissionLine(rule.category(), rule.basis(), rule.rate(), amount));
            commissionCost = commissionCost.add(amount);
            if ("DRIVER".equals(rule.category()) || "HELPER".equals(rule.category())) {
                crewCommission = crewCommission.add(amount);
            }
        }
        BigDecimal crewAdjustments = money(zero(input.allowance()).add(zero(input.overtime()))
            .add(zero(input.extraCommission())).add(zero(input.extraHelperCommission())), input.decimals());
        BigDecimal external = money(input.externalCost(), input.decimals());
        BigDecimal cost = purchase.add(distanceCost).add(commissionCost).add(crewAdjustments).add(external);
        BigDecimal balance = crewCommission.add(crewAdjustments).subtract(money(input.advanceAmount(), input.decimals()));
        return new Totals(sale, purchase, distanceCost, commissionCost, external, crewAdjustments, cost, sale.subtract(cost),
            quantities.size() == 1 ? quantities.values().iterator().next() : null, quantities, balance, materials, costs, commissions);
    }

    private static BigDecimal pricingQuantity(ProjectInputs.Material material, Inputs inputs) {
        return switch (material.priceBasis()) {
            case "FIXED", "FIXED_LANE" -> BigDecimal.ONE;
            case "PER_TRIP" -> BigDecimal.valueOf(inputs.trips());
            case "PER_KM" -> positive(inputs.distanceKm(), "Enter the route distance for per-kilometre pricing");
            case "PER_TONNE" -> positive(material.weightTonnes(), "Enter the material weight for per-tonne pricing");
            case "PER_PALLET" -> material.quantity();
            case "PER_UNIT" -> material.quantity();
            case "PER_DAY" -> positive(inputs.days(), "Enter chargeable days for per-day pricing");
            default -> throw invalid("Select a supported material pricing basis");
        };
    }

    private static CostLine km(String category, BigDecimal rate, Inputs input) {
        return new CostLine(category, zero(rate), input.costDistanceKm(),
            money(zero(rate).multiply(input.costDistanceKm()), input.decimals()));
    }

    private static BigDecimal positive(BigDecimal value, String message) {
        if (value == null || value.signum() <= 0) throw invalid(message);
        return value;
    }

    static BigDecimal zero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }

    private static BigDecimal money(BigDecimal value, int decimals) {
        return zero(value).setScale(decimals, RoundingMode.HALF_UP);
    }
}
