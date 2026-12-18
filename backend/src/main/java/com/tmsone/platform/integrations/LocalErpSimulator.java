package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.IntegrationStore.*;

import com.tmsone.platform.database.DatabaseScope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class LocalErpSimulator {
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._/-]{0,79}");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final String TEMPORARY_TIMEOUT = "ERP_TEMPORARY_TIMEOUT";
    private static final String DRAFT_CONFLICT = "ERP_DRAFT_CONFLICT";
    private final IntegrationStore store;
    private final boolean enabled;
    private final UUID branchId;

    LocalErpSimulator(IntegrationStore store, Environment environment,
                      @Value("${tmsone.integrations.erp-simulator.enabled:false}") boolean enabled,
                      @Value("${tmsone.integrations.erp-simulator.branch-id:}") String branch) {
        this.store = store;
        this.enabled = enabled && environment.acceptsProfiles(Profiles.of("staging & !production"));
        this.branchId = !this.enabled || branch.isBlank() ? null : UUID.fromString(branch.strip());
    }

    boolean available(Scope scope) {
        return enabled && scope.branch().equals(branchId);
    }

    DatabaseScope.Branch retryBranch() {
        return branchId==null ? null : store.activeSimulatorBranch(branchId);
    }

    @Transactional(readOnly = true)
    List<SimulatorInvoiceOption> drafts(Scope scope) {
        requireAvailable(scope);
        return store.simulatorInvoiceOptions(scope);
    }

    @Transactional
    Receipt submit(Scope scope, UUID invoiceId) {
        requireAvailable(scope);
        var draft = store.simulatorDraft(scope,invoiceId);
        if (draft == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer invoice draft not found in this branch");
        }
        String fingerprint = fingerprint(draft);
        if (fingerprint == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"The draft does not match the ERP simulator invoice format");
        }
        UUID connector = store.simulatorConnector(scope);
        OffsetDateTime acceptedAt = OffsetDateTime.now(ZoneOffset.UTC);
        var acknowledgement = new ErpAcknowledgement(draft.reference(),"SIM-"+fingerprint.substring(0,20),
            "DRAFT_ACCEPTED",acceptedAt);
        UUID delivery = store.newSimulatorDelivery(scope,connector,new SimulatorSnapshot(invoiceId,fingerprint,acknowledgement));
        if (delivery == null) {
            UUID existing = store.existingSimulatorDelivery(scope,invoiceId);
            if (!store.simulatorSnapshot(scope,existing).fingerprint().equals(fingerprint)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The draft changed after the simulator accepted it. Open the existing delivery to retry.");
            }
            return store.receipt(scope,existing);
        }
        store.finish(scope,delivery,true,"ERP_DRAFT_ACCEPTED",acceptedAt);
        store.audit(scope,delivery,"integration_delivery","integration.erp_simulator.draft_accepted",null);
        return store.receipt(scope,delivery);
    }

    // IntegrationOperations locks the delivery before recording a retry.
    @Transactional(propagation = Propagation.MANDATORY)
    Receipt retry(Scope scope, UUID deliveryId) {
        requireAvailable(scope);
        OffsetDateTime startedAt = OffsetDateTime.now(ZoneOffset.UTC);
        boolean sameDraft = matchesDraft(scope,deliveryId);
        String result = sameDraft ? "ERP_DRAFT_REPLAYED" : DRAFT_CONFLICT;
        store.finish(scope,deliveryId,sameDraft,result,startedAt);
        store.audit(scope,deliveryId,"integration_delivery","integration.erp_simulator.delivery_retried",result);
        return store.receipt(scope,deliveryId);
    }

    @Transactional
    Receipt simulateTimeout(Scope scope, UUID deliveryId, int timeouts) {
        requireAvailable(scope);
        var delivery = store.delivery(scope,deliveryId,true);
        if (!ERP_SIMULATOR_MODE.equals(delivery.executionMode())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Local ERP simulator delivery not found in this branch");
        }
        if ("RETRY".equals(delivery.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"An automatic retry is already scheduled");
        }
        if (!matchesDraft(scope,deliveryId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Restore the acknowledged draft before simulating a timeout");
        }
        OffsetDateTime startedAt = OffsetDateTime.now(ZoneOffset.UTC);
        store.finishSimulatorAttempt(scope,deliveryId,false,TEMPORARY_TIMEOUT,startedAt,0,timeouts-1,nextAttempt(startedAt,0));
        store.audit(scope,deliveryId,"integration_delivery","integration.erp_simulator.timeout_simulated",TEMPORARY_TIMEOUT);
        return store.receipt(scope,deliveryId);
    }

    @Transactional
    boolean retryNextDue(DatabaseScope.Branch branch) {
        if (!branch.branch().equals(branchId)) return false;
        var retry = store.lockNextSimulatorRetry(branch);
        if (retry==null) return false;

        var scope = new Scope(branch.tenant(),branch.branch(),retry.actorId());
        UUID delivery = retry.deliveryId();
        OffsetDateTime startedAt = OffsetDateTime.now(ZoneOffset.UTC);
        int count = retry.count()+1;
        String result = DRAFT_CONFLICT;
        boolean success = false;
        int remainingTimeouts = 0;
        OffsetDateTime nextAttemptAt = null;
        if (matchesDraft(scope,delivery)) {
            if (retry.remainingTimeouts()==0) {
                success = true;
                result = "ERP_AUTO_RETRY_REPLAYED";
            } else if (count < ERP_AUTOMATIC_RETRY_LIMIT) {
                remainingTimeouts = retry.remainingTimeouts()-1;
                nextAttemptAt = nextAttempt(startedAt,count);
                result = TEMPORARY_TIMEOUT;
            } else {
                result = "ERP_AUTO_RETRY_EXHAUSTED";
            }
        }
        store.finishSimulatorAttempt(scope,delivery,success,result,startedAt,count,remainingTimeouts,nextAttemptAt);
        store.audit(scope,delivery,"integration_delivery","integration.erp_simulator.automatic_retry_attempted",result);
        return true;
    }

    private boolean matchesDraft(Scope scope, UUID deliveryId) {
        var snapshot = store.simulatorSnapshot(scope,deliveryId);
        var draft = store.simulatorDraft(scope,snapshot.invoiceId());
        return draft != null && snapshot.fingerprint().equals(fingerprint(draft));
    }

    private static OffsetDateTime nextAttempt(OffsetDateTime startedAt, int count) {
        return startedAt.plusSeconds(15L << count);
    }

    private void requireAvailable(Scope scope) {
        if (!available(scope)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"The local ERP simulator is not enabled for this branch");
        }
    }

    private static String fingerprint(SimulatorInvoice draft) {
        if (!REFERENCE.matcher(draft.reference()).matches() || !CURRENCY.matcher(draft.currency()).matches()
                || draft.subtotal().signum() < 0 || draft.tax().signum() < 0
                || draft.subtotal().add(draft.tax()).compareTo(draft.total()) != 0) return null;

        // Use the pilot receiver's canonical property order and integer minor units.
        String canonical = String.format(Locale.ROOT,"""
            {"id":"%s","reference":"%s","currency":"%s","subtotal":%d,"tax":%d,"total":%d}""",
                draft.id(),draft.reference(),draft.currency(),draft.subtotal().movePointRight(2).longValueExact(),
                draft.tax().movePointRight(2).longValueExact(),draft.total().movePointRight(2).longValueExact());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required for ERP simulator receipts",unavailable);
        }
    }
}
