package com.tmsone.platform.commercial;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class CommercialBillingInputs {
    private CommercialBillingInputs() { }

    record Charge(@NotNull UUID orderId, @NotBlank @Pattern(regexp = CommercialMasterCodes.CODE) String chargeCode,
            @NotBlank @Size(max = 240) String description,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount) { }

    record Invoice(@NotEmpty @Size(max = 50) List<@NotNull UUID> orderIds,
            @NotNull LocalDate invoiceDate, @Min(0) @Max(365) Integer paymentTermsDays,
            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal taxRate,
            @Size(max = 40) String sellerTaxId, @Size(max = 40) String customerTaxId,
            @Size(max = 120) String purchaseReference, @Size(max = 2000) String notes,
            @Size(max = 100) List<@NotNull @Valid Charge> charges, @Valid TaxIdentity taxIdentity) { }

    record TaxIdentity(@NotBlank @Pattern(regexp = "UAE_VAT|COMMERCIAL|CONFIGURED_TAX") String regime,
            @Size(max = 500) String sellerAddress, @Size(max = 500) String customerAddress, Boolean customerRegistered,
            @Size(max = 40) String sellerTaxId, @Size(max = 40) String customerTaxId) {
        boolean usesMasterDetails() {
            return sellerAddress == null && customerAddress == null && customerRegistered == null
                && sellerTaxId == null && customerTaxId == null;
        }
    }

    record AdjustLine(@NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal netAmount,
            @NotBlank @Size(max = 500) String reason) { }

    record InvoiceAction(@NotBlank @Pattern(regexp = "APPROVE|REOPEN|ISSUE|VOID|CREDIT|LINK_EXPORT") String action,
            @Size(max = 1000) String notes, @Size(max = 120) String reference, @Valid TaxIdentity taxIdentity) { }

    record Settlement(@NotNull UUID tripId, @NotBlank @Pattern(regexp = "DRIVER|CARRIER") String payeeType,
            UUID driverId, @Size(max = 180) String payeeName,
            @NotBlank @Pattern(regexp = "PER_TRIP|PER_DAY|PER_KM|HOURLY|FIXED|SALARY") String payBasis,
            @NotNull @DecimalMin("0.001") @Digits(integer = 9, fraction = 3) BigDecimal units,
            @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal unitRate,
            @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal allowances,
            @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal deductions,
            @Size(max = 120) String sourceReference, @Size(max = 2000) String notes,
            @Pattern(regexp = "ALLOCATED_FIXED|ACTUAL_METERED") String driverSplitBasis, UUID costVehicleId, UUID carrierRecoveryId,
            UUID carrierId) { }

    record SettlementAction(@NotBlank @Pattern(regexp = "APPROVE|REOPEN|SETTLE|VOID|LINK_EXPORT") String action,
            @Size(max = 1000) String notes, @Size(max = 120) String reference) { }
}
