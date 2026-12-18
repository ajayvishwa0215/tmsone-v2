package com.tmsone.platform.projects;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

final class ProjectInputs {
    private ProjectInputs() { }

    record Project(
        @Min(1) Integer version,
        @NotBlank @Size(max = 180) String name,
        @NotBlank @Pattern(regexp = "STANDARD|CONTRACTUAL|ADHOC") String projectType,
        @NotNull UUID customerId,
        UUID contractId,
        @Size(max = 120) String quotationReference,
        @Pattern(regexp = "SCHEDULED|IN_PROGRESS|COMPLETED|CANCELLED") String status,
        @NotNull LocalDate bookingDate,
        @NotNull LocalDate startDate,
        LocalDate endDate,
        @Size(max = 120) String department,
        @Size(max = 180) String salesperson,
        @Valid Consignor consignor,
        @Size(max = 120) String beCode,
        @Size(max = 120) String blCode,
        @Size(max = 120) String voyage,
        @Size(max = 180) String vessel,
        LocalDate berthingDate,
        @Min(0) @Max(3650) Integer demurrageFreeDays,
        @DecimalMin("0") @Digits(integer = 14, fraction = 3) BigDecimal quantity,
        @Size(max = 40) String unit,
        @DecimalMin("0") @Digits(integer = 14, fraction = 3) BigDecimal weightTonnes,
        Boolean mobileSync,
        Boolean containerRequired,
        @Size(max = 100) List<@NotNull @Valid Material> materials,
        @Size(max = 500) List<@NotNull @Valid Container> containers,
        @Valid CostRates costRates,
        @Size(max = 6) List<@NotNull @Valid CommissionRate> commissionRates
    ) { }

    record Consignor(
        @Size(max = 120) String reference,
        @Size(max = 180) String name,
        @Size(max = 80) String country,
        @Size(max = 120) String city,
        @Size(max = 360) String streetAddress,
        @Size(max = 40) String postalCode,
        @Size(max = 60) String phone,
        @Size(max = 60) String sitePhone,
        @Size(max = 60) String fax,
        @Size(max = 240) String webAddress
    ) { }

    record Material(
        UUID id,
        UUID laneId,
        UUID materialId,
        @Size(max = 400) String description,
        @Size(max = 120) String materialType,
        @Size(max = 120) String materialSubtype,
        @NotBlank @Pattern(regexp = "FIXED|FIXED_LANE|PER_TRIP|PER_KM|PER_TONNE|PER_UNIT|PER_PALLET|PER_DAY") String priceBasis,
        @NotBlank @Size(max = 40) String unit,
        @NotNull @DecimalMin("0.001") @Digits(integer = 14, fraction = 3) BigDecimal quantity,
        @DecimalMin("0") @Digits(integer = 14, fraction = 3) BigDecimal weightTonnes,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal standardUnitPrice,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal buyUnitPrice,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal sellUnitPrice,
        @Size(max = 40) List<@NotNull @Valid Charge> charges
    ) { }

    record Charge(
        @NotBlank @Size(max = 20) String chargeCode,
        @Size(max = 240) String description,
        @DecimalMin("0.001") @Digits(integer = 14, fraction = 3) BigDecimal quantity,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal buyUnitPrice,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal sellUnitPrice,
        @Pattern(regexp = "INTERNAL|EXTERNAL") String mode,
        UUID helperId,
        @Size(max = 120) String vehicleReference
    ) { }

    record Container(
        UUID id,
        UUID containerMasterId,
        @Size(max = 60) String containerNumber,
        @NotBlank @Size(max = 80) String sealNumber,
        @Min(20) @Max(45) Integer sizeFt,
        @Size(max = 80) String containerType,
        @Size(max = 180) String commodity
    ) { }

    record CostRates(
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal salary,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal fuel,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal vehicle,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal trailer,
        @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal other
    ) { }

    record CommissionRate(
        @NotBlank @Pattern(regexp = "ROUTE|VEHICLE|TRAILER|TRIP|DRIVER|HELPER") String category,
        @NotBlank @Pattern(regexp = "FIXED|PER_KM|PER_TRIP|PERCENT_OF_REVENUE") String basis,
        @NotNull @DecimalMin("0") @Digits(integer = 13, fraction = 4) BigDecimal rate
    ) { }

    record Stopover(@NotNull UUID locationId, @Size(max = 500) String notes) { }

    record Job(
        @Min(1) Integer version,
        @Pattern(regexp = "SCHEDULED|IN_PROGRESS|COMPLETED|CANCELLED") String status,
        @Size(max = 120) String deliveryOrderReference,
        UUID containerId,
        UUID consigneeId,
        @NotNull LocalDateTime startAt,
        LocalDateTime endAt,
        @Pattern(regexp = "INTERNAL|EXTERNAL") String executionMode,
        @Size(max = 40) String equipment,
        UUID vehicleId,
        UUID trailerId,
        UUID driverId,
        UUID helperId,
        UUID laneId,
        @Pattern(regexp = "PROJECT|ALL") String routeSource,
        UUID originId,
        UUID destinationId,
        @Size(max = 50) List<@NotNull @Valid Stopover> stopovers,
        UUID orderId,
        UUID tripId,
        @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal distanceKm,
        @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal costDistanceKm,
        UUID costStartLocationId,
        UUID costEndLocationId,
        @DecimalMin("0") @Digits(integer = 7, fraction = 3) BigDecimal days,
        @Min(1) @Max(10000) Integer trips,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal allowance,
        @DecimalMin("0") @Digits(integer = 12, fraction = 3) BigDecimal fuelQuantity,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal fuelCash,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal overtime,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal extraCommission,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal extraHelperCommission,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal serviceAmount,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal advanceAmount,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal externalCost,
        @Size(max = 4000) String remarks,
        @Size(max = 100) List<@NotNull @Valid Material> materials,
        @Valid CostRates costRates,
        @Size(max = 6) List<@NotNull @Valid CommissionRate> commissionRates
    ) { }

    record ProjectAction(@NotNull @Min(1) Integer version, @NotBlank @Pattern(regexp = "REOPEN") String action,
        @NotBlank @Size(max = 500) String reason) { }

    record Action(@NotNull @Min(1) Integer version, @NotBlank @Pattern(regexp = "START|COMPLETE|CANCEL") String action) { }
}
