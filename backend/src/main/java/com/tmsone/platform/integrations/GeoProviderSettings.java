package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.GeoModels.*;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class GeoProviderSettings {
    private final JdbcTemplate jdbc;
    private final GeoRoutingProvider provider;
    GeoProviderSettings(JdbcTemplate jdbc,GeoRoutingProvider provider) {
        this.jdbc=jdbc;
        this.provider=provider;
    }

    public Status status(UUID tenant,UUID branch) {
        Settings settings=jdbc.query("""
            SELECT routing_enabled,geocoding_enabled FROM integration_map_settings WHERE tenant_id=? AND branch_id=?
            """,rs->rs.next()?new Settings(rs.getBoolean(1),rs.getBoolean(2)):new Settings(false,false),tenant,branch);
        return new Status(provider.routingConfigured(),provider.geocodingConfigured(),settings.routingEnabled(),settings.geocodingEnabled());
    }

    @Transactional
    public Status save(UUID tenant,UUID branch,UUID actor,Settings settings) {
        if (settings.routingEnabled()&&!provider.routingConfigured()||settings.geocodingEnabled()&&!provider.geocodingConfigured())
            throw notReady();
        jdbc.update("""
            INSERT INTO integration_map_settings(tenant_id,branch_id,routing_enabled,geocoding_enabled,updated_by)
            VALUES(?,?,?,?,?)
            ON CONFLICT(tenant_id,branch_id) DO UPDATE SET routing_enabled=excluded.routing_enabled,
              geocoding_enabled=excluded.geocoding_enabled,updated_by=excluded.updated_by,updated_at=now()
            """,tenant,branch,settings.routingEnabled(),settings.geocodingEnabled(),actor);
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'integration.maps.settings_updated','integration_map_settings',?,jsonb_build_object('branchId',cast(? AS uuid),
                'routingEnabled',cast(? AS boolean),'geocodingEnabled',cast(? AS boolean)))
            """,tenant,actor,branch.toString(),branch,settings.routingEnabled(),settings.geocodingEnabled());
        return status(tenant,branch);
    }

    public void requireRouting(UUID tenant,UUID branch) {
        Status status=status(tenant,branch);
        if (!status.routingConfigured()||!status.routingEnabled()) throw notReady();
    }
    public void requireGeocoding(UUID tenant,UUID branch) {
        Status status=status(tenant,branch);
        if (!status.geocodingConfigured()||!status.geocodingEnabled()) throw notReady();
    }
    private static ResponseStatusException notReady() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"Configure and enable this maps provider for the branch");
    }
}
