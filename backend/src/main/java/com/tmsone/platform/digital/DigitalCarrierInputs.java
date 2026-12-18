package com.tmsone.platform.digital;

import jakarta.validation.Valid;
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
import java.util.List;
import java.util.UUID;

public final class DigitalCarrierInputs {
    private static final String EQUIPMENT = "ANY|FLATBED|BOX_TRUCK|REEFER|TANKER|LOWBED|CURTAIN_SIDE";

    private DigitalCarrierInputs() { }

    public record Profile(
        @NotBlank @Size(max=40) @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9_-]*") String code,
        @NotBlank @Size(max=180) String name,
        @NotBlank @Size(max=180) String contactName,
        @Email @NotBlank @Size(max=254) String email,
        @Size(max=50) String phone,
        @NotBlank @Size(max=280) String serviceRegions,
        @Size(max=500) String services,
        @Size(max=120) String tradeLicence,
        LocalDate licenceExpiresOn,
        @Size(max=120) String insuranceReference,
        LocalDate insuranceExpiresOn,
        @Size(max=160) String documentReference,
        @Size(max=2000) String notes,
        @Valid OperatingProfile operatingProfile
    ) { }

    public record OperatingProfile(
        @Min(0) @Max(365) Integer paymentTermsDays,
        @NotNull @Size(max=6) List<@NotNull @Pattern(regexp="FLATBED|BOX_TRUCK|REEFER|TANKER|LOWBED|CURTAIN_SIDE") String> equipmentCapabilities,
        boolean handlesDangerousGoods,
        boolean crossBorder,
        boolean temperatureMonitoring
    ) { }

    record ProfileAction(@NotBlank @Pattern(regexp="APPROVE|SUSPEND|REOPEN") String action,
        @Size(max=2000) String notes) { }

    record Capacity(
        UUID carrierId,
        @Size(max=240) String origin,
        @Size(max=240) String destination,
        @NotBlank @Pattern(regexp=EQUIPMENT) String equipment,
        @NotNull LocalDateTime availableFrom,
        @NotNull LocalDateTime availableUntil,
        @NotNull @Min(1) @Max(10000) Integer units,
        @NotNull @DecimalMin("0.001") @Digits(integer=9, fraction=3) BigDecimal payloadTonnes,
        @Size(max=120) String vehicleReference,
        @Size(max=2000) String notes,
        UUID originLocationId,
        UUID destinationLocationId
    ) { }

    record Tender(
        @NotNull UUID tripId,
        @NotNull LocalDateTime pickupAt,
        @NotNull LocalDateTime responseDueAt,
        @NotNull @DecimalMin("0") @Digits(integer=14, fraction=2) BigDecimal budget,
        @Size(max=2000) String requirements,
        @Size(max=40) List<@NotNull UUID> carrierIds
    ) { }

    record Invitations(@NotNull @Size(min=1, max=40) List<@NotNull UUID> carrierIds,
        @Size(max=1500) String note) { }

    record Response(
        UUID carrierId,
        @NotBlank @Pattern(regexp="ACCEPT|DECLINE|CLARIFY") String decision,
        @DecimalMin("0") @Digits(integer=14, fraction=2) BigDecimal quotedRate,
        UUID capacityId,
        @Size(max=120) String vehicleReference,
        @Pattern(regexp="CONFIRMED|REVISED_WINDOW|SUBJECT_TO_CONFIRMATION") String availability,
        LocalDateTime revisedPickupAt,
        @Size(max=2000) String notes
    ) { }

    record TenderAction(@NotBlank @Pattern(regexp="PUBLISH|AWARD|REVOKE|CLOSE|CANCEL|CLARIFICATION") String action,
        UUID responseId, UUID carrierId, @Size(max=2000) String notes) { }
}
