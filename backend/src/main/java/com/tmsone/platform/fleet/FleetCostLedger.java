package com.tmsone.platform.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class FleetCostLedger {
    private final JdbcTemplate jdbc;

    public FleetCostLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID tenantId, UUID branchId, UUID vehicleId, String category, LocalDate incurredOn,
            BigDecimal amount, String sourceType, UUID sourceId, String reference) {
        record(tenantId, branchId, vehicleId, null, category, incurredOn, amount, sourceType, sourceId, reference);
    }

    public void record(UUID tenantId, UUID branchId, UUID vehicleId, UUID tripId, String category, LocalDate incurredOn,
            BigDecimal amount, String sourceType, UUID sourceId, String reference) {
        BigDecimal bookedAmount = amount.setScale(2, RoundingMode.HALF_UP);
        if (bookedAmount.signum() == 0) return;
        jdbc.update("""
            INSERT INTO fleet_cost_entries(tenant_id,branch_id,vehicle_id,trip_id,category,incurred_on,amount,source_type,source_id,reference)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """, tenantId, branchId, vehicleId, tripId, category, incurredOn, bookedAmount, sourceType, sourceId, reference);
    }
}
