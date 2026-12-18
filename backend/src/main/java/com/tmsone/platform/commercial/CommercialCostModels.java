package com.tmsone.platform.commercial;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

final class CommercialCostModels {
    private static final String COST_CATEGORIES =
        "FUEL|DRIVER|MAINTENANCE|PARTS|LABOUR|TYRES|TOLLS|SUBCONTRACTOR|LOADING|UNLOADING|INSURANCE|LEASE_DEPRECIATION|OWNERSHIP|OTHER";

    private CommercialCostModels() { }

    record Scope(UUID tenantId, UUID branchId, UUID actor, String currency, ZoneId timezone) {
        LocalDate today() { return LocalDate.now(timezone); }
    }

    record Context(String currency, LocalDate businessDate, List<String> categories, List<Trip> trips, List<Vehicle> vehicles,
            List<CommercialMasterCodes.Choice> expenseCodes) { }
    record Trip(UUID id, String reference, UUID vehicleId, String vehicleCode, LocalDate serviceOn, String status, UUID trailerId) { }
    record Vehicle(UUID id, String code, String name, String kind) { }

    record CostFact(UUID sourceId, String sourceType, UUID tripId, String tripReference, UUID vehicleId,
            String vehicleCode, String category, LocalDate incurredOn, BigDecimal amount, String kind, String bucket,
            String method, String reference, String notes, boolean reversible) { }

    record ActualInput(UUID tripId, UUID vehicleId,
            @Pattern(regexp = COST_CATEGORIES) String category, @NotNull LocalDate incurredOn,
            @NotNull @DecimalMin("0.01") @Digits(integer = 14, fraction = 2) BigDecimal amount,
            @NotBlank @Size(max = 240) String reference, @Size(max = 2000) String notes,
            @Pattern(regexp=CommercialMasterCodes.CODE) String expenseCode) { }

    record ReversalInput(@NotBlank @Size(max = 2000) String reason) { }

    record ManualActual(UUID id, UUID tripId, UUID vehicleId, String category, LocalDate incurredOn, BigDecimal amount,
            String reference, String notes, UUID reversalOf, String expenseCode) { }

    record EstimateInput(@NotNull UUID tripId, @NotBlank @Pattern(regexp = COST_CATEGORIES) String category,
            @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal amount, @Size(max = 2000) String notes) { }

    record Estimate(UUID tripId, String category, BigDecimal amount, String notes) { }

    record Rule(@NotBlank @Pattern(regexp = COST_CATEGORIES) String category,
            @NotBlank @Pattern(regexp = "TRIP_ONLY|TRUCK_ONLY|SPLIT") String mode,
            @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal tripShare,
            @NotBlank @Pattern(regexp = "NONE|DISTANCE|EQUAL") String unlinkedBasis) { }

    record RuleSet(@NotNull @Size(min = 1, max = 14) List<@NotNull @Valid Rule> rules) { }
}
