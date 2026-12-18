package com.tmsone.platform.transport;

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
import org.springframework.format.annotation.DateTimeFormat;

public final class TransportInputs {
    private TransportInputs() { }

    private static final String EQUIPMENT = "CURTAIN_SIDE|REEFER|FLATBED|TANKER|LOWBED|BOX_TRUCK|ANY";

    public record CustomerInput(
        @Size(max = 40) String code,
        @NotBlank @Size(max = 180) String name,
        @Size(max = 180) String contact,
        @Email @Size(max = 254) String email,
        @Size(max = 40) String phone,
        @Size(max = 500) String billingAddress,
        @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9 -]{0,39}") String trn,
        @Min(0) @Max(365) Integer creditTermsDays,
        @Size(max = 2000) String slaNotes,
        @Pattern(regexp = "EMAIL|SMS|PORTAL|NONE") String notificationPreference,
        Boolean active
    ) { }

    public record ResourceInput(
        @NotBlank @Pattern(regexp = "VEHICLE|TRAILER|DRIVER") String kind,
        @NotBlank @Size(max = 40) String code,
        @NotBlank @Size(max = 180) String name,
        @Pattern(regexp = EQUIPMENT) String equipment,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 9, fraction = 3) BigDecimal capacityTonnes,
        @Min(1) @Max(10000) Integer capacityPallets,
        LocalDate expiryDate,
        @Pattern(regexp = "AVAILABLE|UNAVAILABLE|WORKSHOP|BUSY") String availability
    ) { }

    public record OrderInput(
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
        @NotBlank @Pattern(regexp = EQUIPMENT) String equipment,
        @NotBlank @Pattern(regexp = "STANDARD|EXPRESS|DEDICATED|MULTI_DROP|RETURN_LOAD|INTER_BRANCH|FULL_TRUCKLOAD|PART_LOAD|PRIMARY|SECONDARY|LAST_MILE") String serviceType,
        @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal rate,
        @Size(max = 180) String pickupContact,
        @Size(max = 180) String deliveryContact,
        @Pattern(regexp = "STANDARD|HIGH|CRITICAL") String priority,
        @Size(max = 4000) String instructions,
        @Pattern(regexp = "DRAFT|BOOKED") String status,
        MasterLinks masterData
    ) {
        public OrderInput(UUID customerId,String customerReference,String pickupLocation,String deliveryLocation,
                LocalDateTime pickupAt,LocalDateTime deliveryAt,String cargoDescription,BigDecimal quantity,String unit,
                BigDecimal weightTonnes,String equipment,String serviceType,BigDecimal rate,String pickupContact,
                String deliveryContact,String priority,String instructions,String status) {
            this(customerId,customerReference,pickupLocation,deliveryLocation,pickupAt,deliveryAt,cargoDescription,quantity,unit,
                weightTonnes,equipment,serviceType,rate,pickupContact,deliveryContact,priority,instructions,status,null);
        }
    }

    public record MasterLinks(UUID pickupLocationId,UUID deliveryLocationId,UUID laneId,UUID consigneeId,UUID commodityId,
                              UUID packageId,UUID milestoneTemplateId) { }

    public record LoadInput(
        @NotNull @Size(min = 1, max = 100) List<@NotNull UUID> orderIds,
        UUID vehicleId,
        @Pattern(regexp = EQUIPMENT) String equipment,
        @Size(max = 180) String name,
        @DecimalMin(value = "0", inclusive = false) @Digits(integer = 9, fraction = 3) BigDecimal capacityTonnes
    ) { }

    public record TripInput(
        @Size(max = 100) List<@NotNull UUID> orderIds,
        UUID loadId,
        @Size(max = 500) String cargoDescription,
        @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
        @Size(max = 40) String unit,
        @DecimalMin("0") @Digits(integer = 9, fraction = 3) BigDecimal weightTonnes,
        @Pattern(regexp = EQUIPMENT) String equipment,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal rate,
        UUID vehicleId,
        UUID trailerId,
        UUID driverId,
        UUID helperId,
        LocalDateTime plannedDispatchAt,
        @Pattern(regexp = "CUSTOMER_DELIVERY|PICKUP_DELIVERY|RETURN_BACKHAUL|INTER_BRANCH") String purpose,
        @Size(max = 4000) String notes,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal estimatedFuel,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal estimatedDriverPay,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal estimatedTolls,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal estimatedOther,
        @Size(max = 100) List<@NotNull @Valid StopInput> stops,
        @Pattern(regexp = "DRAFT|PLANNED") String status,
        UUID containerId,
        Boolean removeContainer
    ) { }

    public record StopInput(
        @NotBlank @Pattern(regexp = "PICKUP|DELIVERY|WAYPOINT|BORDER_CHECKPOINT|FUEL_REST") String type,
        @NotBlank @Size(max = 240) String location,
        LocalDateTime appointmentAt,
        @Min(0) @Max(10080) Integer dwellMinutes,
        @Size(max = 180) String loadAction,
        @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
        @Size(max = 180) String contact,
        @Size(max = 2000) String instructions,
        UUID locationId
    ) {
        public StopInput(String type,String location,LocalDateTime appointmentAt,Integer dwellMinutes,String loadAction,
                BigDecimal quantity,String contact,String instructions) {
            this(type,location,appointmentAt,dwellMinutes,loadAction,quantity,contact,instructions,null);
        }
    }

    public record RouteInput(
        @NotBlank @Size(max = 180) String routeName,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2) BigDecimal distanceKm,
        @NotNull @Min(1) @Max(100800) Integer durationMinutes,
        @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal tolls,
        @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal fuel,
        @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal emptyKm,
        @Size(max = 40) String objective
    ) { }

    public record ActionInput(
        @NotBlank @Size(max = 32) String action,
        UUID stopId,
        @Pattern(regexp = "[A-Z][A-Z_]{0,31}") String eventType,
        @Size(max = 4000) String note,
        LocalDateTime occurredAt,
        LocalDateTime eta,
        UUID reasonCodeId
    ) {
        public ActionInput(String action,UUID stopId,String eventType,String note,LocalDateTime occurredAt,LocalDateTime eta) {
            this(action,stopId,eventType,note,occurredAt,eta,null);
        }
    }

    public record PodInput(
        @NotBlank @Size(max = 180) String receiver,
        @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime deliveredAt,
        @NotBlank @Pattern(regexp = "GOOD|SHORTAGE|DAMAGE|PART_DELIVERY") String condition,
        @NotBlank @Pattern(regexp = "RECEIVER_SIGNED|DIGITAL_CONFIRMATION|UNAVAILABLE") String signature,
        @Size(max = 4000) String notes,
        @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal deliveredQuantity,
        @Size(max = 120) String reference,
        UUID requestKey,
        @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal expectedRemainingQuantity,
        UUID reasonCodeId
    ) {
        public PodInput(String receiver,LocalDateTime deliveredAt,String condition,String signature,String notes,
                BigDecimal deliveredQuantity,String reference,UUID requestKey,BigDecimal expectedRemainingQuantity) {
            this(receiver,deliveredAt,condition,signature,notes,deliveredQuantity,reference,requestKey,expectedRemainingQuantity,null);
        }
    }

    public record ReassignInput(
        @NotNull UUID requestKey,
        @NotNull UUID expectedVehicleId, @NotNull UUID expectedDriverId,
        @NotNull UUID vehicleId, @NotNull UUID driverId,
        @NotBlank @Size(max = 2000) String reason,
        @jakarta.validation.constraints.AssertTrue(message = "Confirm the transfer and renewed safety inspection")
        boolean safetyConfirmed
    ) { }

    public record CarrierRecoveryInput(
        @NotNull UUID requestKey, @NotNull UUID expectedAwardId,
        @NotNull UUID expectedVehicleId, @NotNull UUID expectedDriverId,
        @NotNull UUID vehicleId, @NotNull UUID driverId,
        @NotBlank @Size(max = 240) String handoffLocation,
        @NotBlank @Size(max = 120) String releaseReference,
        @NotBlank @Size(max = 2000) String reason,
        @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal carrierPayable,
        @NotBlank @Size(max = 2000) String financialNote,
        @jakarta.validation.constraints.AssertTrue(message = "Confirm agreed release and safe custody transfer")
        boolean safetyConfirmed
    ) { }

    public record CarrierRecoveryAction(
        @NotBlank @Pattern(regexp = "APPROVE|REJECT|WITHDRAW") String action,
        @NotBlank @Size(max = 2000) String note
    ) { }

    public record HandoffInput(
        @NotNull UUID requestKey,
        @NotBlank @Pattern(regexp = "REDELIVERY|NEXT_LEG") String action,
        @NotNull @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal expectedRemainingQuantity,
        @Size(max = 240) String pickupLocation,
        @Size(max = 240) String nextHub,
        @NotNull LocalDateTime plannedDispatchAt,
        @NotBlank @Size(max = 2000) String reason
    ) { }

    public record StartConsignmentInput(
        @NotBlank @Size(max = 240) String hub,
        @NotBlank @Size(max = 2000) String reason
    ) { }
}
