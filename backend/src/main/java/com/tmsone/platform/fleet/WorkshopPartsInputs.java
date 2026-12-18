package com.tmsone.platform.fleet;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

final class WorkshopPartsInputs {
    private static final String CATEGORY = "PREVENTIVE|CORRECTIVE|BREAKDOWN|INSPECTION|TYRE|ELECTRICAL|ENGINE";
    private static final String PRIORITY = "ROUTINE|LOW|NORMAL|HIGH|URGENT";
    private static final String BAY = "BAY_1|BAY_2|BAY_3|BAY_4";

    private WorkshopPartsInputs() { }

    record JobInput(@NotNull UUID vehicleId, @NotBlank @Pattern(regexp = CATEGORY) String category,
            @NotBlank @Size(max = 2000) String description, @NotBlank @Pattern(regexp = PRIORITY) String priority,
            @PositiveOrZero Long odometerKm, @Size(max = 180) String reportedBy, @Size(max = 180) String workshop,
            @Size(max = 180) String mechanic, @Pattern(regexp = BAY) String bay, LocalDate targetDate,
            @PositiveOrZero @Digits(integer = 14, fraction = 2) BigDecimal estimatedLabour,
            @PositiveOrZero @Digits(integer = 14, fraction = 2) BigDecimal estimatedParts,
            boolean blocksDispatch, @Size(max = 2000) String notes) { }

    record ServiceInput(@NotNull UUID vehicleId,
            @NotBlank @Pattern(regexp = "OIL|A_SERVICE|B_SERVICE|BRAKE_INSPECTION|TYRE_INSPECTION|FULL_PREVENTIVE") String servicePackage,
            LocalDate dueDate, @PositiveOrZero Long dueOdometerKm, @Size(max = 180) String workshop,
            @Pattern(regexp = BAY) String bay, @Size(max = 2000) String notes) { }

    record BreakdownInput(@NotNull UUID vehicleId, @NotNull LocalDateTime breakdownAt,
            @NotBlank @Size(max = 240) String location, @NotBlank @Size(max = 2000) String description,
            @NotBlank @Pattern(regexp = "MINOR|MAJOR|IMMOBILIZED|SAFETY_CRITICAL") String severity,
            UUID driverId, @Size(max = 180) String driverContact,
            @NotBlank @Pattern(regexp = "YES|NO|ASSESS") String recoveryRequired,
            boolean replacementNeeded, UUID tripId, boolean blocksDispatch, @Size(max = 2000) String notes) { }

    record JobAction(@NotBlank @Pattern(regexp = "START|WAIT_FOR_PARTS|RESUME|COMPLETE|CANCEL|UPDATE_RECOVERY|NOTE") String action,
            @Pattern(regexp = BAY) String bay, @Size(max = 180) String mechanic,
            @PositiveOrZero @Digits(integer = 14, fraction = 2) BigDecimal actualLabour,
            @PositiveOrZero @Digits(integer = 14, fraction = 2) BigDecimal actualOther,
            @Pattern(regexp = "YES|NO|ASSESS") String recoveryRequired, Boolean replacementNeeded,
            UUID replacementVehicleId, @Size(max = 2000) String note) { }

    record ScheduleAction(@NotBlank @Pattern(regexp = "CONVERT|CANCEL") String action, @Size(max = 2000) String note) { }

    record StoreInput(@NotBlank @Size(max = 40) String code, @NotBlank @Size(max = 180) String name) { }

    record PartInput(@NotBlank @Size(max = 60) String sku, @NotBlank @Size(max = 180) String description,
            @Size(max = 500) String specification, @NotBlank @Size(max = 20) String unit,
            @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 3) BigDecimal reorderLevel,
            UUID partTypeId, Boolean clearPartType) { }

    record ReceiptInput(UUID partId, @Size(max = 60) String sku, @Size(max = 180) String description,
            @Size(max = 500) String specification,
            @PositiveOrZero @Digits(integer = 13, fraction = 3) BigDecimal reorderLevel,
            @NotNull UUID storeId, @NotBlank @Size(max = 60) String bin,
            @Size(max = 180) String supplier, @Size(max = 120) String purchaseOrder,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 3) BigDecimal quantity,
            @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 4) BigDecimal unitCost,
            @Size(max = 120) String batchSerial, @NotNull LocalDate receivedDate, UUID requestId,
            @Size(max = 2000) String notes) { }

    record ReservationInput(@NotNull UUID jobId, @NotNull UUID balanceId,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 3) BigDecimal quantity,
            @Size(max = 2000) String notes) { }

    record IssueInput(@NotNull UUID jobId, UUID balanceId, UUID reservationId,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 3) BigDecimal quantity,
            @NotBlank @Size(max = 180) String mechanic, @NotNull LocalDate issueDate, @Size(max = 2000) String notes) { }

    record ReturnInput(@NotNull UUID issueId,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 3) BigDecimal quantity,
            @NotBlank @Pattern(regexp = "UNUSED|SEALED|DAMAGED|WARRANTY") String condition,
            @NotNull UUID storeId, @NotBlank @Size(max = 60) String bin, @NotBlank @Size(max = 2000) String reason,
            @NotNull LocalDate returnDate) { }

    record SupplierReturnInput(@NotNull UUID receiptId, @NotNull UUID requestKey,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 3) BigDecimal quantity,
            @NotNull LocalDate returnDate, @NotBlank @Size(max = 2000) String reason) { }

    record PurchaseInput(UUID partId, @Size(max = 60) String sku, @Size(max = 180) String description,
            @Size(max = 500) String specification, @Size(max = 180) String supplier, @NotNull UUID storeId,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 3) BigDecimal quantity,
            @NotNull LocalDate requiredDate, UUID jobId, @Size(max = 2000) String reason) { }

    record PurchaseOrderInput(@NotBlank @Size(max = 180) String supplier,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 4) BigDecimal unitPrice) { }

    record PurchaseAction(@NotBlank @Pattern(regexp = "APPROVE|REJECT|CANCEL") String action,
            @Size(max = 2000) String note) { }
}
