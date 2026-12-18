package com.tmsone.platform.fleet;

import jakarta.validation.constraints.DecimalMax;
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
import java.util.UUID;

public final class TyreInputs {
    static final String CONDITIONS = "GOOD|MONITOR|REPAIR|REMOVE_FROM_SERVICE";

    private TyreInputs() { }

    public record Register(
        @NotBlank @Size(max = 60) String serial,
        @NotBlank @Size(max = 180) String brandModel,
        @NotBlank @Size(max = 90) String tyreSize,
        @NotNull LocalDate purchasedOn,
        @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal purchaseCost,
        @NotNull @DecimalMin("0") @DecimalMax("60") @Digits(integer = 2, fraction = 2) BigDecimal initialTreadMm,
        @Size(max = 180) String supplier,
        @NotBlank @Size(max = 120) String storeLocation,
        @Size(max = 2000) String notes
    ) { }

    public record UpdateMaster(
        @NotBlank @Size(max = 180) String brandModel,
        @NotBlank @Size(max = 90) String tyreSize,
        @Size(max = 180) String supplier,
        @NotNull LocalDate purchasedOn,
        @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal purchaseCost
    ) { }

    public record Inspect(
        UUID fitmentId,
        @NotNull LocalDate inspectedOn,
        @NotNull @DecimalMin("0") @DecimalMax("60") @Digits(integer = 2, fraction = 2) BigDecimal treadMm,
        @NotNull @DecimalMin("0") @DecimalMax("400") @Digits(integer = 3, fraction = 2) BigDecimal pressurePsi,
        @NotBlank @Pattern(regexp = CONDITIONS) String condition,
        @NotBlank @Size(max = 180) String inspector,
        @Min(0) @Max(99_999_999L) Long observedOdometerKm,
        LocalDate nextInspectionOn,
        @Size(max = 2000) String notes
    ) { }

    public record Move(
        UUID fitmentId,
        @NotNull UUID vehicleId,
        @NotBlank @Size(max = 24) String position,
        @Min(0) @Max(99_999_999L) Long fromOdometerKm,
        @NotNull @Min(0) @Max(99_999_999L) Long toOdometerKm,
        @NotNull LocalDate movedOn,
        @NotBlank @Pattern(regexp = "INITIAL_FIT|ROTATION|REPLACEMENT|RETREAD_RETURN|VEHICLE_TRANSFER") String reason,
        boolean swap,
        UUID swapWithFitmentId,
        @Size(max = 2000) String notes
    ) { }

    public record Remove(
        UUID fitmentId,
        @NotNull @Min(0) @Max(99_999_999L) Long odometerKm,
        @NotNull LocalDate removedOn,
        @NotBlank @Size(max = 120) String storeLocation,
        @NotBlank @Pattern(regexp = "ROTATION|REPLACEMENT|INSPECTION|REPAIR|SEASONAL_STORAGE|END_OF_LIFE|OTHER") String reason,
        @Size(max = 2000) String notes
    ) { }

    public record SendRetread(
        UUID fitmentId,
        @Min(0) @Max(99_999_999L) Long removedOdometerKm,
        @NotNull LocalDate sentOn,
        @NotNull @DecimalMin("0") @DecimalMax("60") @Digits(integer = 2, fraction = 2) BigDecimal treadMm,
        @NotBlank @Size(max = 180) String supplier,
        @NotBlank @Size(max = 120) String pattern,
        @NotNull LocalDate expectedOn,
        @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal quotedCost,
        @Size(max = 2000) String notes
    ) { }

    public record ReceiveRetread(
        @NotNull LocalDate returnedOn,
        @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal actualCost,
        @NotNull @DecimalMin("0") @DecimalMax("60") @Digits(integer = 2, fraction = 2) BigDecimal returnedTreadMm,
        @NotBlank @Size(max = 120) String storeLocation,
        @Size(max = 120) String receiptReference,
        @Size(max = 2000) String notes
    ) { }

    public record Dispose(
        UUID fitmentId,
        @Min(0) @Max(99_999_999L) Long removedOdometerKm,
        @NotNull LocalDate disposedOn,
        @NotBlank @Pattern(regexp = "END_OF_LIFE|DAMAGE|WARRANTY_RETURN|RECYCLING|OTHER") String reason,
        @Size(max = 2000) String notes
    ) { }
}
