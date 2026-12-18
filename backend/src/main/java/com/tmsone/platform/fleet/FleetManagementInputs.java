package com.tmsone.platform.fleet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class FleetManagementInputs {
    private FleetManagementInputs() { }

    static final String EQUIPMENT = "CURTAIN_SIDE|REEFER|FLATBED|TANKER|LOWBED|BOX_TRUCK|ANY";
    static final String ASSET_CLASS = "PRIME_MOVER|TRAILER|REFRIGERATED|FLATBED|TANKER|LOWBED|BOX_TRUCK|OTHER";
    static final String AVAILABILITY = "AVAILABLE|ON_TRIP|WORKSHOP|INSPECTION_HOLD|OUT_OF_SERVICE|OFF_DUTY";

    public record AssetInput(
        @NotBlank @Pattern(regexp = "VEHICLE|TRAILER") String kind,
        @NotBlank @Size(max = 40) String code,
        @NotBlank @Size(max = 180) String name,
        @NotBlank @Pattern(regexp = ASSET_CLASS) String vehicleClass,
        @NotBlank @Pattern(regexp = "OWNED|LEASED|SUBCONTRACTED") String ownership,
        @NotBlank @Pattern(regexp = EQUIPMENT) String equipment,
        @Size(max = 40) String vin,
        @Size(max = 240) String configuration,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 9, fraction = 3) BigDecimal capacityTonnes,
        @Min(1) @Max(10000) Integer capacityPallets,
        LocalDate inServiceDate,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal acquisitionCost,
        @Min(0) @Max(99999999) Long odometerKm,
        LocalDate expiryDate,
        LocalDate insuranceExpiry,
        @Size(max = 4000) String notes,
        JsonNode tyreCount,
        @Valid AssetProfile profile,
        @Valid AssetRegistration registration
    ) { }

    public record AssetRegistration(
        @Size(max=80) String make, @Size(max=80) String model, @Size(max=80) String engineNumber,
        @Pattern(regexp="[A-Z]{2}") String country, @Size(max=80) String state,
        @Size(max=80) String accountReference, @Size(max=100) String insurancePolicy,
        @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal depreciationPct,
        @Min(1) @Max(100) Integer compartments, @Size(max=240) String fittings, @Size(max=240) String productDescription
    ) { }

    public record AssetProfile(
        @Pattern(regexp = "DIESEL|PETROL|ELECTRIC|HYBRID|CNG|OTHER") String fuelType,
        @DecimalMin(".001") @Digits(integer = 5, fraction = 3) BigDecimal cargoVolumeCbm,
        @DecimalMin(".5") @DecimalMax("10") @Digits(integer = 2, fraction = 2) BigDecimal heightM,
        @DecimalMin(".5") @DecimalMax("8") @Digits(integer = 1, fraction = 2) BigDecimal widthM,
        @DecimalMin("1") @DecimalMax("40") @Digits(integer = 2, fraction = 2) BigDecimal lengthM,
        @DecimalMin("1") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal grossTonnes,
        @DecimalMin(".5") @DecimalMax("40") @Digits(integer = 2, fraction = 2) BigDecimal maxAxleTonnes,
        @Min(2) @Max(20) Integer axles,
        @Min(1) @Max(1700) Integer insideLengthCm,
        @Min(1) @Max(300) Integer insideWidthCm,
        @Min(1) @Max(380) Integer insideHeightCm,
        @Min(1) @Max(300) Integer doorWidthCm,
        @Min(1) @Max(380) Integer doorHeightCm
    ) { }

    public record DriverInput(
        @NotBlank @Size(max = 40) String code,
        @NotBlank @Size(max = 180) String name,
        @NotBlank @Size(max = 80) String licenseNumber,
        @NotNull LocalDate expiryDate,
        @Size(max = 180) String qualification,
        @Size(max = 50) String phone,
        @Email @Size(max = 254) String email,
        LocalDate medicalExpiry,
        @NotBlank @Pattern(regexp = "SALARY|PER_TRIP|PER_DAY|PER_KM|HOURLY") String payBasis,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal payRate,
        @Size(max = 180) String emergencyContact,
        @Size(max = 4000) String notes,
        @Valid DriverProfile profile
    ) { }

    public record DriverProfile(
        @Pattern(regexp = "LIGHT|HEAVY|OTHER") String licenseClass,
        LocalTime shiftStart,
        LocalTime shiftEnd,
        UUID defaultVehicleId
    ) { }

    public record AvailabilityInput(
        @NotBlank @Pattern(regexp = AVAILABILITY) String state,
        @NotNull LocalDateTime effectiveFrom,
        @NotBlank @Pattern(regexp = "TRIP_ASSIGNMENT|WORKSHOP_REPAIR|INSPECTION|BREAKDOWN|COMPLIANCE_HOLD|SHIFT|OTHER") String reason,
        UUID relatedTripId,
        @Size(max = 120) String relatedWorkOrder,
        @Size(max = 2000) String notes
    ) { }

    public record ComplianceInput(
        @NotNull UUID resourceId,
        UUID parentId,
        @NotBlank @Pattern(regexp = "DOCUMENT|INSPECTION|INCIDENT") String recordType,
        @NotBlank @Size(max = 180) String requirement,
        @NotNull LocalDate dueDate,
        @NotBlank @Pattern(regexp = "NORMAL|MEDIUM|HIGH|CRITICAL") String priority,
        @NotBlank @Pattern(regexp = "OPEN|SCHEDULED|EVIDENCE_REQUIRED|UNDER_REVIEW") String status,
        @NotBlank @Size(max = 180) String owner,
        @Size(max = 120) String externalReference,
        @Size(max = 4000) String notes,
        UUID documentTypeId
    ) { }

    public record ComplianceAction(
        @NotBlank @Pattern(regexp = "SUBMIT_REVIEW|REQUEST_EVIDENCE|APPROVE|RESOLVE|REOPEN") String action,
        LocalDate validUntil,
        @Size(max = 4000) String notes
    ) { }

    public record ComplianceRules(
        @NotNull @Min(0) @Max(365) Integer reminderDays,
        @NotNull @Min(0) @Max(365) Integer attentionDays,
        @NotNull @Min(0) @Max(365) Integer urgentDays,
        boolean blockExpiredDocuments,
        boolean blockCriticalDefects,
        boolean requireClosureEvidence
    ) { }
}
