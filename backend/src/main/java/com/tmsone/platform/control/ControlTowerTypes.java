package com.tmsone.platform.control;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

final class ControlTowerTypes {
    private ControlTowerTypes() { }

    record Scope(UUID tenant,UUID branch,ZoneId timezone,String currency,Set<String> permissions,Instant fetchedAt) {
        LocalDateTime now() { return LocalDateTime.ofInstant(fetchedAt,timezone); }
        LocalDate today() { return now().toLocalDate(); }
        boolean can(String permission) { return permissions.contains(permission); }
        MapSqlParameterSource sql() {
            return new MapSqlParameterSource("tenant",tenant).addValue("branch",branch)
                .addValue("timezone",timezone.getId()).addValue("currency",currency).addValue("today",today()).addValue("now",now());
        }
        Freshness freshness() { return new Freshness(fetchedAt,today(),timezone.getId(),currency); }
    }

    record Freshness(Instant fetchedAt,LocalDate businessDate,String timezone,String currency) { }

    record Metrics(long activeTrips,long delayedTrips,long ordersToDispatch,long unassignedOrders,
                   long workshopJobs,long missingPod,long readyDrivers,
                   @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal issuedNetRevenue) { }

    record Trend(LocalDate date,long completedTrips,long orderedPickups,
                 @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal issuedNetRevenue) { }

    record LaneVolume(String origin,String destination,long orders) { }

    record LaneRanking(LocalDate from,LocalDate to,List<LaneVolume> lanes) { }

    record Fleet(long total,long available,long busy,long workshop,long unavailable) { }

    record Alert(String kind,String group,String severity,UUID entityId,UUID tripId,String reference,String subject,
                 String status,LocalDateTime happenedAt,Long quantity,long totalOfKind) { }

    record RecentTrip(UUID id,String reference,String orderReference,long orderCount,String vehicleCode,String driverName,
                      String routeName,String origin,String destination) { }

    record Overview(Freshness freshness,boolean revenueVisible,Metrics metrics,Fleet fleet,List<Trend> trend,
                    List<Alert> alerts,List<RecentTrip> recentTrips) { }

    record GpsPosition(BigDecimal latitude,BigDecimal longitude,Instant observedAt,Instant appliedAt,
                       BigDecimal speedKph,BigDecimal headingDegrees,boolean stale) { }

    record VehiclePosition(UUID vehicleId,String vehicleCode,GpsPosition position) { }

    record Live(Freshness freshness,Metrics metrics,List<Map<String,Object>> trips,List<Alert> alerts,
                List<VehiclePosition> positions) { }

    record Drill(Freshness freshness,String kind,long total,List<Map<String,Object>> records) { }

    record ForecastPoint(LocalDate date,long bookedOrders,Integer historyProjection,long demand,Integer orderCapacity,Integer shortfall) { }

    record Forecast(Freshness freshness,int lookbackDays,int forecastDays,long historicalOrders,long nonzeroDemandDays,
                    long completedTrips,BigDecimal observedOrdersPerTrip,long readyVehicles,long readyDrivers,
                    List<ForecastPoint> points,List<Alert> alerts,List<AssignmentHint> assignmentHints) { }

    record AssignmentHint(UUID orderId,String orderReference,String pickupLocation,String deliveryLocation,String equipment,
                          LocalDateTime pickupAt,UUID vehicleId,String vehicleCode,String vehicleName) { }
}
