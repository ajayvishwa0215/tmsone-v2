package com.tmsone.platform.fleet;

import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

record FleetManagementScope(UUID tenantId, UUID branchId, UUID actorId) {
    MapSqlParameterSource parameters() {
        return new MapSqlParameterSource()
            .addValue("tenant", tenantId)
            .addValue("branch", branchId)
            .addValue("actor", actorId);
    }
}
