package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DigitalEvents {
    private final JdbcTemplate jdbc;

    DigitalEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Scope scope, String eventKey, String entityType, UUID entityId) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,?,?,jsonb_build_object('branchId',?::text,'actorKind',?::text))
            """, scope.tenant(),scope.actor(),eventKey,entityType,entityId.toString(),scope.branch(),scope.kind());
        jdbc.update("""
            INSERT INTO digital_outbox(tenant_id,branch_id,event_key,entity_type,entity_id,actor_id)
            VALUES (?,?,?,?,?,?)
            """, scope.tenant(),scope.branch(),eventKey,entityType,entityId,scope.actor());
    }
}
