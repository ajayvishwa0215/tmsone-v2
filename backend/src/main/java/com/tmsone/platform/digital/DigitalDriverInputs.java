package com.tmsone.platform.digital;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;

final class DigitalDriverInputs {
    private DigitalDriverInputs() { }

    record Action(
        @NotBlank @Pattern(regexp = "ACKNOWLEDGE|DEPART|CHECK_IN|TRIP_CHECK_IN|TRIP_CHECK_OUT|ARRIVE_STOP|COMPLETE_STOP|DELAY|UPDATE_ETA|REQUEST_CLOSE|CLOSE|RETURN_CLOSE")
            String action,
        UUID driverId, UUID stopId,
        LocalDateTime occurredAt, LocalDateTime eta,
        @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal loadedQuantity,
        @Size(max = 240) String location,
        @Size(max = 1000) String note
    ) { }

    record Inspection(
        UUID driverId, @NotNull Boolean tyresOk, @NotNull Boolean brakesOk, @NotNull Boolean lightsOk,
        @NotNull Boolean paperworkOk, @NotNull Boolean loadSecure, @Size(max = 2000) String note
    ) { }

    record Incident(
        UUID driverId,
        @NotBlank @Pattern(regexp = "BREAKDOWN|SAFETY|CARGO_DAMAGE|SITE_ISSUE|OTHER") String incidentType,
        @NotBlank @Pattern(regexp = "LOW|MEDIUM|HIGH|CRITICAL") String severity,
        @NotBlank @Size(max = 240) String location,
        @NotBlank @Size(max = 3000) String details,
        LocalDateTime occurredAt
    ) { }

    record Message(@NotBlank @Size(max = 3000) String message) { }

    record Expense(
        UUID driverId,
        @NotBlank @Pattern(regexp = "FUEL|TOLLS") String category,
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate incurredOn,
        @NotNull @DecimalMin("0.01") @Digits(integer = 14, fraction = 2) BigDecimal amount,
        @NotBlank @Size(max = 120) String reference,
        @Size(max = 2000) String notes
    ) { }

    record ExpenseReview(
        @NotBlank @Pattern(regexp = "VERIFY|RETURN") String decision,
        @Size(max = 2000) String note
    ) { }

    record Resolution(@NotBlank @Size(max = 2000) String note) { }
}
