package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.IntegrationStore.*;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class IntegrationOperations {
    private final IntegrationStore store;
    private final LocalErpSimulator erpSimulator;

    IntegrationOperations(IntegrationStore store,LocalErpSimulator erpSimulator) {
        this.store=store;
        this.erpSimulator=erpSimulator;
    }

    @Transactional(readOnly=true)
    Registry registry(Scope scope) {
        return new Registry(store.counts(scope),store.connectors(scope),store.events(scope),store.deliveries(scope),
            erpSimulator.available(scope));
    }

    Event event(Scope scope,UUID id) { return store.event(scope,id); }

    Receipt delivery(Scope scope,UUID id) { return store.receipt(scope,id); }

    @Transactional
    ConnectorView save(Scope scope,UUID id,IntegrationInputs.Connector input) {
        String key=input.key().toLowerCase(Locale.ROOT);
        rejectSimulatorConnector(key);
        String endpoint=endpoint(input.endpoint());
        String secret=clean(input.secretReference());
        if(secret!=null && Boolean.TRUE.equals(input.clearSecretReference())) throw invalid("Choose either replacement or removal of the credential reference");
        if(new HashSet<>(input.domains()).size()!=input.domains().size()) throw invalid("Select each data domain only once");
        if(input.mappings()!=null) {
            Set<String> targets=new HashSet<>();
            for(var field:input.mappings()) {
                if(!targets.add(field.target().toLowerCase(Locale.ROOT))) throw invalid("Each tmsOne.ai target field accepts one mapping");
            }
        }
        boolean created=id==null;
        if(!created) {
            store.lockConnector(scope,id);
            var old=store.connector(scope,id);
            rejectSimulatorConnector(old.key());
            if(!old.key().equalsIgnoreCase(key)) throw invalid("The connector key stays fixed after creation");
            if(old.provider()!=input.provider()) throw invalid("The provider type stays fixed after creation");
        }
        try {
            id=store.save(scope,id,input,endpoint,input.name().strip(),secret);
        } catch(DuplicateKeyException duplicate) {
            throw conflict("This connector key is already registered in the branch");
        }
        store.audit(scope,id,"integration_connector",created ? "integration.connector.created" : "integration.connector.updated",null);
        return store.connector(scope,id);
    }

    @Transactional
    ConnectorView state(Scope scope,UUID id,IntegrationInputs.Action input) {
        store.lockConnector(scope,id);
        var old=store.connector(scope,id);
        rejectSimulatorConnector(old.key());
        String next=input.action()==IntegrationInputs.Transition.ACTIVATE ? "ACTIVE" : "PAUSED";
        if(next.equals(old.status())) return old;
        if(next.equals("PAUSED") && !"ACTIVE".equals(old.status())) throw conflict("Enable local previews before pausing this connector");
        store.state(scope,id,next);
        store.audit(scope,id,"integration_connector","integration.connector."+input.action().name().toLowerCase(Locale.ROOT),
            clean(input.reason()));
        return store.connector(scope,id);
    }

    @Transactional
    Receipt test(Scope scope,UUID connectorId) {
        var connector=store.connector(scope,connectorId);
        rejectSimulatorConnector(connector.key());
        UUID id=store.newPreview(scope,connectorId,null);
        finish(scope,id,connector,null);
        store.audit(scope,id,"integration_delivery","integration.connector.tested_locally",null);
        return store.receipt(scope,id);
    }

    @Transactional
    Receipt preview(Scope scope,UUID eventId,UUID connectorId) {
        var event=store.event(scope,eventId);
        var connector=store.connector(scope,connectorId);
        rejectSimulatorConnector(connector.key());
        UUID id=store.newPreview(scope,connectorId,event);
        if(id==null)return store.receipt(scope,store.previewFor(scope,connectorId,eventId));
        finish(scope,id,connector,event);
        store.audit(scope,id,"integration_delivery","integration.event.previewed_locally",null);
        return store.receipt(scope,id);
    }

    @Transactional
    Receipt retry(Scope scope,UUID id,Runnable authorizeErpRetry) {
        var delivery=store.delivery(scope,id,true);
        if (ERP_SIMULATOR_MODE.equals(delivery.executionMode())) {
            authorizeErpRetry.run();
            if ("RETRY".equals(delivery.status())) throw conflict("An automatic retry is already scheduled");
            return erpSimulator.retry(scope,id);
        }
        if(!"LOCAL_PREVIEW".equals(delivery.executionMode()) || !"FAILED".equals(delivery.status())) {
            throw conflict("Retry is available for failed local previews");
        }
        var connector=store.connector(scope,delivery.connectorId());
        Event event=delivery.sourceEventId()==null ? null : store.event(scope,delivery.sourceEventId());
        finish(scope,id,connector,event);
        store.audit(scope,id,"integration_delivery","integration.preview.retried_locally",null);
        return store.receipt(scope,id);
    }

    private static void rejectSimulatorConnector(String key) {
        if (ERP_SIMULATOR_CONNECTOR_KEY.equals(key)) {
            throw conflict("The local ERP simulator connector is managed by its dedicated workflow");
        }
    }

    private void finish(Scope scope,UUID id,ConnectorView connector,Event event) {
        OffsetDateTime start=OffsetDateTime.now();
        String failure=null;
        if("PAUSED".equals(connector.status())) failure="CONNECTOR_PAUSED";
        else if(event!=null) {
            if(!"ACTIVE".equals(connector.status())) failure="CONNECTOR_NOT_ENABLED";
            else if(connector.direction()==IntegrationInputs.Direction.INBOUND) failure="OUTBOUND_DISABLED";
            else if(event.schemaVersion()!=1) failure="UNSUPPORTED_ENVELOPE_VERSION";
        }
        store.finish(scope,id,failure==null,failure==null ? event==null ? "CONFIGURATION_VALIDATED_LOCALLY" : "EVENT_ENVELOPE_VALIDATED_LOCALLY" : failure,start);
    }

    private static String endpoint(String value) {
        String endpoint=clean(value);
        if(endpoint==null)return null;
        try {
            URI uri=URI.create(endpoint);
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                    || uri.getQuery()!=null || uri.getFragment()!=null) throw new IllegalArgumentException();
            return uri.toASCIIString();
        } catch(IllegalArgumentException invalid) {
            throw invalid("Enter an HTTPS endpoint without credentials, query parameters or a fragment");
        }
    }

    private static String clean(String value) { return value==null || value.isBlank() ? null : value.strip(); }

    private static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
}
