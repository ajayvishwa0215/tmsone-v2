package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.transport.TransportInputs.PodInput;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/customer")
class DigitalCustomerController {
    private final DigitalAccess access;
    private final DigitalCustomerStore db;
    private final DigitalCustomerRequests requests;
    private final DigitalCustomerShipments shipments;
    private final DigitalCustomerMessages messages;

    DigitalCustomerController(DigitalAccess access, DigitalCustomerStore db, DigitalCustomerRequests requests,
            DigitalCustomerShipments shipments, DigitalCustomerMessages messages) {
        this.access = access;
        this.db = db;
        this.requests = requests;
        this.shipments = shipments;
        this.messages = messages;
    }

    @GetMapping
    Map<String, Object> workspace(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        var scope = scope(user, tenantId, branchId, "view");
        var availableCustomers = db.rows(scope, """
            SELECT id,code,name,contact,email,phone FROM transport_customers c
            WHERE tenant_id=:tenant AND branch_id=:branch AND (:internal OR c.id=CAST(:subject AS uuid))
            ORDER BY c.name,c.code
            """);
        var requestRows = requests.list(scope);
        var shipmentRows = shipments.list(scope);
        var threadRows = messages.list(scope);
        Set<String> requestStatus = scope.internal() ? Set.of("SUBMITTED", "UNDER_REVIEW", "APPROVED") : Set.of("RETURNED");
        String awaiting = scope.internal() ? "CUSTOMER" : "OPERATIONS";
        return Map.of(
            "currency", scope.currency(), "timezone", scope.timezone().getId(), "businessDate", LocalDate.now(scope.timezone()),
            "customers", availableCustomers, "requests", requestRows, "shipments", shipmentRows, "threads", threadRows,
            "counts", Map.of(
                "review", requestRows.stream().filter(row -> requestStatus.contains(row.get("status"))).count(),
                "messages", threadRows.stream().filter(row -> "OPEN".equals(row.get("status")) && awaiting.equals(row.get("lastSide"))).count(),
                "activeShipments", shipmentRows.stream().filter(row -> Set.of("DISPATCHED","IN_TRANSIT","DELAYED").contains(row.get("status"))).count()));
    }

    @GetMapping("/requests/{id}")
    Map<String, Object> request(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id) {
        return requests.detail(scope(user, tenantId, branchId, "view"), id);
    }

    @GetMapping("/request-masters")
    List<DigitalCustomerMasterChoices.Choice> requestMasters(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@RequestParam UUID customerId) {
        return requests.masterChoices(scope(user,tenantId,branchId,"view"),customerId);
    }

    @GetMapping("/requests/{id}/withdrawal-reasons")
    List<DigitalCustomerMasterChoices.Reason> withdrawalReasons(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable UUID id) {
        return requests.withdrawalReasons(scope(user,tenantId,branchId,"update"),id);
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createRequest(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody DigitalCustomerInputs.Request input) {
        return requests.create(scope(user, tenantId, branchId, "create"), input);
    }

    @PutMapping("/requests/{id}")
    Map<String, Object> editRequest(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody DigitalCustomerInputs.Request input) {
        return requests.edit(scope(user, tenantId, branchId, "update"), id, input);
    }

    @PostMapping("/requests/{id}/actions")
    Map<String, Object> requestAction(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody DigitalCustomerInputs.RequestAction input) {
        String permission = Set.of("APPROVE","REJECT","CONVERT").contains(input.action()) ? "approve" : "update";
        return requests.action(scope(user, tenantId, branchId, permission), id, input);
    }

    @GetMapping("/shipments/{id}")
    Map<String, Object> shipment(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id) {
        return shipments.detail(scope(user, tenantId, branchId, "view"), id);
    }

    @GetMapping("/shipments/{id}/pod")
    ResponseEntity<byte[]> pod(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
            @PathVariable UUID id) {
        var attachment = shipments.attachment(scope(user, tenantId, branchId, "view"), id);
        return DigitalFiles.download(new DigitalFiles.FileData(attachment.name(), attachment.type(), attachment.bytes()));
    }

    @PostMapping(path = "/shipments/{id}/pod", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> recordPod(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @ModelAttribute PodInput input,
            @RequestParam(name = "file", required = false) MultipartFile file) {
        return shipments.recordProof(access.require(user, tenantId, branchId, "update", null), id, input, file);
    }

    @GetMapping("/messages/{id}")
    Map<String, Object> thread(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id) {
        return messages.detail(scope(user, tenantId, branchId, "view"), id);
    }

    @PostMapping("/messages")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> createThread(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody DigitalCustomerInputs.NewThread input) {
        return messages.create(scope(user, tenantId, branchId, "create"), input);
    }

    @PostMapping("/messages/{id}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> reply(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody DigitalCustomerInputs.Reply input) {
        return messages.reply(scope(user, tenantId, branchId, "update"), id, input);
    }

    @PostMapping("/messages/{id}/actions")
    Map<String, Object> threadAction(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID id, @Valid @RequestBody DigitalCustomerInputs.ThreadAction input) {
        return messages.action(scope(user, tenantId, branchId, "update"), id, input);
    }

    private Scope scope(CurrentUser user, UUID tenant, UUID branch, String operation) {
        return access.require(user, tenant, branch, operation, "CUSTOMER");
    }
}
