package com.tmsone.platform.digital;

import com.tmsone.platform.transport.TransportInputs.MasterLinks;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

final class DigitalCustomerInputs {
    private DigitalCustomerInputs() { }

    record Request(
        @NotNull UUID customerId,
        @Size(max = 120) String customerReference,
        @NotBlank @Size(max = 240) String pickupLocation,
        @NotBlank @Size(max = 240) String deliveryLocation,
        @NotNull LocalDateTime pickupAt,
        LocalDateTime deliveryAt,
        @NotBlank @Size(max = 500) String cargoDescription,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 11, fraction = 3) BigDecimal quantity,
        @NotBlank @Size(max = 40) String unit,
        @NotNull @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal weightTonnes,
        @NotBlank @Pattern(regexp = "CURTAIN_SIDE|REEFER|FLATBED|TANKER|LOWBED|BOX_TRUCK|ANY") String equipment,
        @NotBlank @Pattern(regexp = "STANDARD|EXPRESS|DEDICATED|MULTI_DROP|RETURN_LOAD|INTER_BRANCH|FULL_TRUCKLOAD|PART_LOAD|PRIMARY|SECONDARY|LAST_MILE")
        String serviceType,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal targetRate,
        @Size(max = 180) String pickupContact,
        @Size(max = 180) String deliveryContact,
        @NotBlank @Pattern(regexp = "STANDARD|HIGH|CRITICAL") String priority,
        @Size(max = 4000) String instructions,
        @Min(1) Integer version,
        MasterLinks masterData
    ) { }

    record RequestAction(
        @NotBlank @Pattern(regexp = "SUBMIT|WITHDRAW|REVIEW|RETURN|APPROVE|REJECT|CONVERT") String action,
        @NotNull @Min(1) Integer version,
        @Size(max = 2000) String note,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal approvedRate,
        UUID reasonCodeId
    ) { }

    record NewThread(
        @NotNull UUID customerId,
        UUID requestId,
        UUID orderId,
        @NotBlank @Size(max = 180) String subject,
        @NotBlank @Size(max = 4000) String body
    ) { }

    record Reply(@NotBlank @Size(max = 4000) String body) { }

    record ThreadAction(@NotBlank @Pattern(regexp = "CLOSE|REOPEN") String action) { }
}
