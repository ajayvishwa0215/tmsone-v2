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
import java.util.List;
import java.util.UUID;

final class CommercialRateInputs {
    static final String BASES = "PER_TRIP|PER_KM|PER_TONNE|PER_PALLET|PER_DAY|FIXED_LANE|MIXED_TARIFF";
    static final String EQUIPMENT = "CURTAIN_SIDE|REEFER|FLATBED|TANKER|LOWBED|BOX_TRUCK|ANY";
    static final String SERVICES = "STANDARD|EXPRESS|DEDICATED|FULL_TRUCKLOAD|PART_LOAD|MULTI_DROP|RETURN_LOAD|PRIMARY|SECONDARY|LAST_MILE|INTER_BRANCH";

    private CommercialRateInputs() { }

    record Terms(
        UUID contractId,
        UUID customerId,
        @Size(max = 40) String contractCode,
        @Size(max = 180) String contractName,
        @Size(max = 240) String origin,
        @Size(max = 240) String destination,
        @Pattern(regexp = EQUIPMENT) String equipment,
        @Pattern(regexp = SERVICES) String serviceType,
        @NotBlank @Pattern(regexp = BASES) String basis,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal unitRate,
        @DecimalMin("0") @Digits(integer = 12, fraction = 4) BigDecimal variableKmRate,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal minimumCharge,
        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal fuelSurchargePct,
        @NotNull LocalDate effectiveFrom,
        LocalDate effectiveTo,
        @Size(max = 40) List<@NotNull @Valid ChargeInput> accessorials,
        @Size(max = 2000) String notes,
        UUID laneId,UUID originZoneId,UUID destinationZoneId,
        @DecimalMin("0") @Digits(integer=9,fraction=3) BigDecimal minimumTonnes,
        @DecimalMin("0.001") @Digits(integer=9,fraction=3) BigDecimal belowTonnes
    ) { }

    record ChargeInput(
        @NotBlank @Pattern(regexp = CommercialMasterCodes.CODE) String code,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 14, fraction = 2) BigDecimal amount
    ) { }

    record Action(@NotBlank @Pattern(regexp = "SUBMIT|WITHDRAW|APPROVE|RETURN_TO_DRAFT|SUSPEND") String action,
                  @Size(max = 2000) String reason) { }

    record QuoteInput(
        UUID orderId,
        UUID customerId,
        @Size(max = 240) String origin,
        @Size(max = 240) String destination,
        @Pattern(regexp = EQUIPMENT) String equipment,
        @Pattern(regexp = SERVICES) String serviceType,
        LocalDate serviceDate,
        @DecimalMin("0") @Digits(integer = 10, fraction = 3) BigDecimal distanceKm,
        @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal tonnes,
        @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal pallets,
        @DecimalMin("0") @Digits(integer = 7, fraction = 3) BigDecimal chargeDays,
        UUID laneId,UUID originZoneId,UUID destinationZoneId
    ) { }
}
