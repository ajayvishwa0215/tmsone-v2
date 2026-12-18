package com.tmsone.platform.transport;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

final class TransportScheduleTypes {
    private TransportScheduleTypes() { }

    enum Mode { OWN_FLEET, SUBHIRE, MIXED }
    enum Allocation { OWN_FLEET, SUBHIRE, UNASSIGNED }
    enum Reason { ORDER_UNAVAILABLE, PICKUP_PASSED, DELIVERY_WINDOW, FLEET_UNAVAILABLE, TENDER_DEADLINE, NO_CARRIER_CAPACITY }

    record Input(@NotNull @Size(min=1,max=50) List<@NotNull UUID> orderIds,
                 @NotNull Mode mode, @Min(1) @Max(1440) int durationMinutes,
                 @Min(15) @Max(1440) Integer tenderLeadMinutes,
                 @DecimalMin("0.01") @Digits(integer=14,fraction=2) BigDecimal tenderBudget) { }

    record Line(UUID orderId, String reference, String origin, String destination, String equipment,
                String departure, String arrival, String deadline, String orderVersion, Allocation allocation,
                UUID vehicleId, String vehicle, UUID driverId, String driver, UUID carrierId, String carrier,
                UUID capacityId, String responseDue, Reason reason) { }

    record Plan(List<Line> lines) { }
    record Proposal(UUID id, String expiresAt, Plan plan) { }
    record AppliedLine(UUID orderId, String orderReference, UUID tripId, String tripReference, UUID tenderId, String tenderReference) { }
    record Receipt(List<AppliedLine> created) { }
}
