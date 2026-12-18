package com.tmsone.platform.integrations;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.integrations.IntegrationInputs.Direction;
import com.tmsone.platform.integrations.IntegrationInputs.Domain;
import com.tmsone.platform.integrations.IntegrationInputs.Mapping;
import com.tmsone.platform.integrations.IntegrationInputs.Provider;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Repository
class IntegrationStore {
    static final String ERP_SIMULATOR_MODE = "LOCAL_ERP_SIMULATOR";
    static final String ERP_SIMULATOR_CONNECTOR_KEY = "local-erp-simulator";
    static final String ERP_SIMULATOR_ADAPTER_VERSION = "local-simulator-v1";
    static final int ERP_AUTOMATIC_RETRY_LIMIT = 3;
    private static final String CONNECTOR = """
        SELECT id,connector_key,display_name,provider_type,status,config::text AS config,secret_reference IS NOT NULL AS has_secret,
               updated_at FROM integration_connectors WHERE tenant_id=:tenant AND branch_id=:branch
        """;
    private static final String EVENT = """
        SELECT id,event_key,entity_type,entity_id,schema_version,status,created_at,published_at
        FROM digital_outbox WHERE tenant_id=:tenant AND branch_id=:branch
        """;
    private static final String DELIVERY = """
        SELECT d.id,d.connector_id,c.display_name AS connector_name,d.direction,d.message_type,d.execution_mode,
               d.status,d.attempts,d.source_event_id,d.created_at,d.completed_at,d.next_attempt_at,d.automatic_retry_count,
               CASE WHEN d.execution_mode='LOCAL_ERP_SIMULATOR' THEN d.payload->>'invoiceReference' END AS invoice_reference
        FROM integration_deliveries d JOIN integration_connectors c ON (c.tenant_id,c.branch_id,c.id)=(d.tenant_id,d.branch_id,d.connector_id)
        WHERE d.tenant_id=:tenant AND d.branch_id=:branch
        """;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    IntegrationStore(NamedParameterJdbcTemplate jdbc,ObjectMapper json) {
        this.jdbc=jdbc;
        this.json=json;
    }

    List<ConnectorView> connectors(Scope scope) {
        return jdbc.query(CONNECTOR+" ORDER BY display_name,id",values(scope),this::connectorRow);
    }

    ConnectorView connector(Scope scope, UUID id) {
        return require(jdbc.query(CONNECTOR+" AND id=:id",values(scope,"id",id),this::connectorRow),"Connector");
    }

    void lockConnector(Scope scope, UUID id) {
        require(jdbc.queryForList("SELECT id FROM integration_connectors WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id FOR UPDATE",
            values(scope,"id",id)),"Connector");
    }

    void shareConnector(Scope scope, UUID id) {
        require(jdbc.queryForList("SELECT id FROM integration_connectors WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id FOR SHARE",
            values(scope,"id",id)),"Connector");
    }

    UUID save(Scope scope,UUID id,IntegrationInputs.Connector input,String endpoint,String name,String secret) {
        var config=new Config(input.direction(),input.domains(),endpoint,input.adapterVersion(),
            input.mappings()==null ? List.of() : input.mappings());
        var values=values(scope,"id",id,"key",input.key().toLowerCase(Locale.ROOT),"name",name,"provider",input.provider().name(),
            "config",json.writeValueAsString(config),"secret",secret,"clear",Boolean.TRUE.equals(input.clearSecretReference()));
        if (id==null) {
            return jdbc.queryForObject("""
                INSERT INTO integration_connectors(tenant_id,branch_id,connector_key,display_name,provider_type,config,secret_reference)
                VALUES(:tenant,:branch,:key,:name,:provider,cast(:config as jsonb),:secret) RETURNING id
                """,values,UUID.class);
        }
        jdbc.update("""
            UPDATE integration_connectors SET display_name=:name,provider_type=:provider,config=cast(:config as jsonb),
                secret_reference=CASE WHEN :clear THEN NULL ELSE COALESCE(:secret,secret_reference) END,updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """,values);
        return id;
    }

    void state(Scope scope,UUID id,String status) {
        jdbc.update("""
            UPDATE integration_connectors SET status=:status,updated_at=now() WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """,values(scope,"id",id,"status",status));
    }

    List<Event> events(Scope scope) {
        return jdbc.query(EVENT+" ORDER BY created_at DESC,id DESC LIMIT 250", values(scope),EVENT_ROW);
    }

    Event event(Scope scope,UUID id) {
        return require(jdbc.query(EVENT+" AND id=:id", values(scope,"id",id),EVENT_ROW),"Outbox event");
    }

    List<Delivery> deliveries(Scope scope) {
        return jdbc.query(DELIVERY+" ORDER BY d.created_at DESC,d.id DESC LIMIT 250",values(scope),DELIVERY_ROW);
    }

    Delivery delivery(Scope scope,UUID id,boolean lock) {
        return require(jdbc.query(DELIVERY+" AND d.id=:id"+(lock ? " FOR UPDATE OF d" : ""),
            values(scope,"id",id),DELIVERY_ROW),"Delivery");
    }

    Receipt receipt(Scope scope,UUID id) {
        Delivery delivery = delivery(scope,id,false);
        return new Receipt(delivery,jdbc.query("""
            SELECT a.attempt_no,a.outcome,a.summary,u.display_name,a.started_at,a.completed_at
            FROM integration_delivery_attempts a JOIN app_users u ON u.id=a.actor_id
            WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.delivery_id=:id AND a.attempt_no<=:attempts
            ORDER BY a.attempt_no DESC
            """,values(scope,"id",id,"attempts",delivery.attempts()),(rs,n)->new Attempt(rs.getInt("attempt_no"),rs.getString("outcome"),rs.getString("summary"),
                rs.getString("display_name"),rs.getObject("started_at",OffsetDateTime.class),rs.getObject("completed_at",OffsetDateTime.class))),
            ERP_SIMULATOR_MODE.equals(delivery.executionMode()) ? simulatorSnapshot(scope,id).acknowledgement() : null,
            delivery.automaticRetry());
    }

    List<SimulatorInvoiceOption> simulatorInvoiceOptions(Scope scope) {
        return jdbc.query("""
            SELECT id,reference FROM commercial_invoices
            WHERE tenant_id=:tenant AND branch_id=:branch AND document_type='INVOICE' AND status='DRAFT'
            ORDER BY invoice_on DESC,created_at DESC,id DESC LIMIT 100
            """,values(scope),(rs,n)->new SimulatorInvoiceOption(rs.getObject("id",UUID.class),rs.getString("reference")));
    }

    SimulatorInvoice simulatorDraft(Scope scope,UUID id) {
        return jdbc.query("""
            SELECT id,reference,currency,net_amount,tax_amount,total_amount
            FROM commercial_invoices WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                AND document_type='INVOICE' AND status='DRAFT' FOR SHARE
            """,values(scope,"id",id),(rs,n)->new SimulatorInvoice(rs.getObject("id",UUID.class),rs.getString("reference"),
                rs.getString("currency"),rs.getBigDecimal("net_amount"),rs.getBigDecimal("tax_amount"),rs.getBigDecimal("total_amount")))
            .stream().findFirst().orElse(null);
    }

    UUID simulatorConnector(Scope scope) {
        var config = new Config(Direction.OUTBOUND,List.of(Domain.INVOICES),null,ERP_SIMULATOR_ADAPTER_VERSION,List.of());
        var args = values(scope,"key",ERP_SIMULATOR_CONNECTOR_KEY,"config",json.writeValueAsString(config));
        var created = jdbc.query("""
            INSERT INTO integration_connectors(tenant_id,branch_id,connector_key,display_name,provider_type,status,config)
            VALUES(:tenant,:branch,:key,'Local ERP simulator','ERP','ACTIVE',cast(:config as jsonb))
            ON CONFLICT (tenant_id,branch_id,connector_key) DO NOTHING RETURNING id
            """,args,(rs,n)->rs.getObject("id",UUID.class));
        if (!created.isEmpty()) {
            UUID id = created.getFirst();
            audit(scope,id,"integration_connector","integration.erp_simulator.connector_created",null);
            return id;
        }
        ConnectorView connector = require(jdbc.query(CONNECTOR+" AND connector_key=:key",args,this::connectorRow),"ERP simulator connector");
        if (connector.provider()!=Provider.ERP || connector.direction()!=Direction.OUTBOUND
                || !List.of(Domain.INVOICES).equals(connector.domains()) || !"ACTIVE".equals(connector.status())
                || !ERP_SIMULATOR_ADAPTER_VERSION.equals(connector.adapterVersion())
                || connector.endpoint()!=null || connector.hasSecretReference()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"The reserved ERP simulator connector key is already in use");
        }
        return connector.id();
    }

    UUID newSimulatorDelivery(Scope scope,UUID connector,SimulatorSnapshot snapshot) {
        var rows = jdbc.query("""
            INSERT INTO integration_deliveries(tenant_id,branch_id,connector_id,direction,message_type,idempotency_key,
                execution_mode,requested_by,payload)
            VALUES(:tenant,:branch,:connector,'OUTBOUND','TMSONE.ERP.CUSTOMER_INVOICE_DRAFT',:key,
                'LOCAL_ERP_SIMULATOR',:actor,
                jsonb_build_object('externalDelivery',false,'invoiceId',cast(:invoiceId as text),'invoiceReference',cast(:reference as text),
                    'fingerprint',cast(:fingerprint as text),'acknowledgementId',cast(:acknowledgement as text),
                    'acknowledgedAt',cast(cast(:time as timestamptz) as text)))
            ON CONFLICT (tenant_id,idempotency_key) DO NOTHING RETURNING id
            """,values(scope,"connector",connector,"key",simulatorKey(snapshot.invoiceId()),"invoiceId",snapshot.invoiceId(),
                "reference",snapshot.acknowledgement().invoiceReference(),"fingerprint",snapshot.fingerprint(),
                "acknowledgement",snapshot.acknowledgement().acknowledgementId(),"time",snapshot.acknowledgement().acknowledgedAt()),
            (rs,n)->rs.getObject("id",UUID.class));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    UUID existingSimulatorDelivery(Scope scope,UUID invoice) {
        return require(jdbc.query("""
            SELECT id FROM integration_deliveries WHERE tenant_id=:tenant AND branch_id=:branch
                AND idempotency_key=:key AND execution_mode='LOCAL_ERP_SIMULATOR'
            """,values(scope,"key",simulatorKey(invoice)),(rs,n)->rs.getObject("id",UUID.class)),"ERP simulator delivery");
    }

    SimulatorSnapshot simulatorSnapshot(Scope scope,UUID id) {
        return require(jdbc.query("""
            SELECT cast(payload->>'invoiceId' as uuid) AS invoice_id,payload->>'invoiceReference' AS invoice_reference,
                payload->>'fingerprint' AS fingerprint,payload->>'acknowledgementId' AS acknowledgement_id,
                cast(payload->>'acknowledgedAt' as timestamptz) AS acknowledged_at
            FROM integration_deliveries WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                AND execution_mode='LOCAL_ERP_SIMULATOR'
            """,values(scope,"id",id),(rs,n)->new SimulatorSnapshot(rs.getObject("invoice_id",UUID.class),
                rs.getString("fingerprint"),new ErpAcknowledgement(rs.getString("invoice_reference"),rs.getString("acknowledgement_id"),
                    "DRAFT_ACCEPTED",rs.getObject("acknowledged_at",OffsetDateTime.class)))),"ERP simulator delivery");
    }

    DatabaseScope.Branch activeSimulatorBranch(UUID branch) {
        return jdbc.query("""
            SELECT b.tenant_id,b.id FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.id=:branch AND b.active AND t.status='ACTIVE'
            """,new MapSqlParameterSource("branch",branch),(rs,n)->new DatabaseScope.Branch(
                rs.getObject("tenant_id",UUID.class),rs.getObject("id",UUID.class))).stream().findFirst().orElse(null);
    }

    ScheduledRetry lockNextSimulatorRetry(DatabaseScope.Branch branch) {
        var args = new MapSqlParameterSource("tenant",branch.tenant()).addValue("branch",branch.branch());
        return jdbc.query("""
            SELECT d.id,d.automatic_retry_count,d.simulated_timeouts_remaining,a.actor_id
            FROM integration_deliveries d JOIN integration_delivery_attempts a
              ON (a.tenant_id,a.branch_id,a.delivery_id,a.attempt_no)=(d.tenant_id,d.branch_id,d.id,d.attempts)
            WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND d.execution_mode='LOCAL_ERP_SIMULATOR'
              AND d.status='RETRY' AND d.next_attempt_at<=now()
            ORDER BY d.next_attempt_at,d.id LIMIT 1 FOR UPDATE OF d SKIP LOCKED
            """,args,(rs,n)->new ScheduledRetry(rs.getObject("id",UUID.class),rs.getObject("actor_id",UUID.class),
                rs.getInt("automatic_retry_count"),rs.getInt("simulated_timeouts_remaining"))).stream().findFirst().orElse(null);
    }

    private static String simulatorKey(UUID invoice) {
        return ERP_SIMULATOR_CONNECTOR_KEY+":"+invoice;
    }

    UUID newPreview(Scope scope,UUID connector,Event event) {
        String type=event==null ? "TMSONE.CONNECTOR.TEST" : event.eventKey();
        String key=event==null ? null : "local-preview:"+connector+":"+event.id();
        var rows=jdbc.query("""
            INSERT INTO integration_deliveries(tenant_id,branch_id,connector_id,direction,message_type,idempotency_key,
                execution_mode,source_event_id,requested_by,payload)
            VALUES(:tenant,:branch,:connector,'OUTBOUND',:type,:key,'LOCAL_PREVIEW',:source,:actor,jsonb_build_object('externalDelivery',false))
            ON CONFLICT (tenant_id,idempotency_key) DO NOTHING RETURNING id
            """,values(scope,"connector",connector,"type",type,"key",key,"source",event==null ? null : event.id()),
            (rs,n)->rs.getObject("id",UUID.class));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    UUID previewFor(Scope scope,UUID connector,UUID source) {
        return require(jdbc.query("""
            SELECT id FROM integration_deliveries WHERE tenant_id=:tenant AND branch_id=:branch AND connector_id=:connector
              AND source_event_id=:source AND execution_mode='LOCAL_PREVIEW' FOR UPDATE
            """,values(scope,"connector",connector,"source",source),(rs,n)->rs.getObject("id",UUID.class)),"Local preview");
    }

    void finish(Scope scope,UUID id,boolean success,String note,OffsetDateTime start) {
        finishAttempt(scope,id,success,note,start,null,null,null);
    }

    void finishSimulatorAttempt(Scope scope,UUID id,boolean success,String note,OffsetDateTime start,
                                int automaticRetryCount,int remainingTimeouts,OffsetDateTime nextAttemptAt) {
        finishAttempt(scope,id,success,note,start,automaticRetryCount,remainingTimeouts,nextAttemptAt);
    }

    private void finishAttempt(Scope scope,UUID id,boolean success,String note,OffsetDateTime start,
                               Integer automaticRetryCount,Integer remainingTimeouts,OffsetDateTime nextAttemptAt) {
        String outcome=success ? "SUCCEEDED" : "FAILED";
        OffsetDateTime end=OffsetDateTime.now();
        var args=values(scope,"id",id,"outcome",outcome,"summary",note,"error",success ? null : note,"start",start,"end",end,
            "deliveryStatus",nextAttemptAt==null ? outcome : "RETRY")
            .addValue("completed",nextAttemptAt==null ? end : null,Types.TIMESTAMP_WITH_TIMEZONE)
            .addValue("next",nextAttemptAt,Types.TIMESTAMP_WITH_TIMEZONE)
            .addValue("automaticRetryCount",automaticRetryCount,Types.SMALLINT)
            .addValue("remainingTimeouts",remainingTimeouts,Types.SMALLINT);
        Integer count=jdbc.queryForObject("""
            UPDATE integration_deliveries SET status=:deliveryStatus,attempts=attempts+1,last_error=:error,
                completed_at=:completed,next_attempt_at=:next,
                automatic_retry_count=coalesce(:automaticRetryCount,automatic_retry_count),
                simulated_timeouts_remaining=coalesce(:remainingTimeouts,simulated_timeouts_remaining)
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id RETURNING attempts
            """,args,Integer.class);
        jdbc.update("""
            INSERT INTO integration_delivery_attempts(tenant_id,branch_id,delivery_id,attempt_no,outcome,summary,actor_id,started_at,completed_at)
            VALUES(:tenant,:branch,:id,:attempt,:outcome,:summary,:actor,:start,:end)
            """,args.addValue("attempt",count));
    }

    Counts counts(Scope scope) {
        return jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM integration_connectors WHERE tenant_id=:tenant AND branch_id=:branch) AS connectors,
                (SELECT count(*) FROM digital_outbox WHERE tenant_id=:tenant AND branch_id=:branch AND status='PENDING') AS pending_events,
                (SELECT count(*) FROM digital_outbox WHERE tenant_id=:tenant AND branch_id=:branch AND status='FAILED') AS failed_events,
                (SELECT count(*) FROM integration_deliveries WHERE tenant_id=:tenant AND branch_id=:branch AND execution_mode='LOCAL_PREVIEW') AS previews,
                (SELECT count(*) FROM integration_deliveries WHERE tenant_id=:tenant AND branch_id=:branch AND execution_mode='LOCAL_PREVIEW' AND status='FAILED') AS failed_previews
            """,values(scope),(rs,n)->new Counts(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5)));
    }

    void audit(Scope scope,UUID entity,String entityType,String key,String reason) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES(:tenant,:actor,:key,:type,:id,jsonb_build_object('branchId',cast(:branch as text),'reason',cast(:reason as text)))
            """,values(scope,"key",key,"type",entityType,"id",entity.toString(),"reason",reason));
    }

    private ConnectorView connectorRow(ResultSet rs,int row) throws SQLException {
        var config=json.readValue(rs.getString("config"),Config.class);
        return new ConnectorView(rs.getObject("id",UUID.class),rs.getString("connector_key"),rs.getString("display_name"),
            Provider.valueOf(rs.getString("provider_type")),rs.getString("status"),config.direction(),config.domains(),config.endpoint(),
            config.adapterVersion(),config.mappings(),rs.getBoolean("has_secret"),rs.getObject("updated_at",OffsetDateTime.class));
    }

    private static final RowMapper<Event> EVENT_ROW=(rs,row)->new Event(rs.getObject("id",UUID.class),
        rs.getString("event_key"),rs.getString("entity_type"),rs.getObject("entity_id",UUID.class),rs.getInt("schema_version"),
        rs.getString("status"),rs.getObject("created_at",OffsetDateTime.class),rs.getObject("published_at",OffsetDateTime.class));

    private static final RowMapper<Delivery> DELIVERY_ROW=(rs,row)-> {
        String mode=rs.getString("execution_mode");
        var automaticRetry=ERP_SIMULATOR_MODE.equals(mode) ? new AutomaticRetry(rs.getInt("automatic_retry_count"),
            ERP_AUTOMATIC_RETRY_LIMIT,rs.getObject("next_attempt_at",OffsetDateTime.class)) : null;
        return new Delivery(rs.getObject("id",UUID.class),rs.getObject("connector_id",UUID.class),rs.getString("connector_name"),
            rs.getString("direction"),rs.getString("message_type"),mode,rs.getString("status"),rs.getInt("attempts"),
            rs.getObject("source_event_id",UUID.class),rs.getObject("created_at",OffsetDateTime.class),
            rs.getObject("completed_at",OffsetDateTime.class),rs.getString("invoice_reference"),automaticRetry);
    };

    private static MapSqlParameterSource values(Scope scope,Object... pairs) {
        var result=new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch()).addValue("actor",scope.actor());
        for(int i=0;i<pairs.length;i+=2)result.addValue((String)pairs[i],pairs[i+1]);
        return result;
    }

    private static <T> T require(List<T> rows,String name) {
        try{return rows.getFirst();}
        catch(NoSuchElementException empty){throw new ResponseStatusException(HttpStatus.NOT_FOUND,name+" not found in this branch");}
    }

    record Scope(UUID tenant,UUID branch,UUID actor) { }
    record Config(Direction direction,List<Domain> domains,String endpoint,String adapterVersion,List<Mapping> mappings) { }
    record ConnectorView(UUID id,String key,String name,Provider provider,String status,Direction direction,List<Domain> domains,
                         String endpoint,String adapterVersion,List<Mapping> mappings,boolean hasSecretReference,OffsetDateTime updatedAt) { }
    record Event(UUID id,String eventKey,String entityType,UUID entityId,int schemaVersion,String status,OffsetDateTime createdAt,OffsetDateTime publishedAt) { }
    record Delivery(UUID id,UUID connectorId,String connectorName,String direction,String messageType,String executionMode,String status,int attempts,
                    UUID sourceEventId,OffsetDateTime createdAt,OffsetDateTime completedAt,
                    @JsonInclude(JsonInclude.Include.NON_NULL) String invoiceReference,
                    @JsonInclude(JsonInclude.Include.NON_NULL) AutomaticRetry automaticRetry) { }
    record Attempt(int attemptNo,String outcome,String summary,String actor,OffsetDateTime startedAt,OffsetDateTime completedAt) { }
    record Receipt(Delivery delivery,List<Attempt> attempts,
                   @JsonInclude(JsonInclude.Include.NON_NULL) ErpAcknowledgement erpAcknowledgement,
                   @JsonInclude(JsonInclude.Include.NON_NULL) AutomaticRetry automaticRetry) { }
    record ErpAcknowledgement(String invoiceReference,String acknowledgementId,String status,OffsetDateTime acknowledgedAt) { }
    record AutomaticRetry(int used,int limit,OffsetDateTime nextAttemptAt) { }
    record ScheduledRetry(UUID deliveryId,UUID actorId,int count,int remainingTimeouts) { }
    record SimulatorSnapshot(UUID invoiceId,String fingerprint,ErpAcknowledgement acknowledgement) { }
    record SimulatorInvoiceOption(UUID id,String reference) { }
    record SimulatorInvoice(UUID id,String reference,String currency,BigDecimal subtotal,BigDecimal tax,BigDecimal total) { }
    record Counts(long connectors,long pendingEvents,long failedEvents,long localPreviews,long failedPreviews) { }
    record Registry(Counts counts,List<ConnectorView> connectors,List<Event> events,List<Delivery> deliveries,
                    boolean erpSimulatorEnabled) { }
}
