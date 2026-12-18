package com.tmsone.platform.digital;

import static com.tmsone.platform.digital.DigitalDriverInputs.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.transport.TransportInputs.PodInput;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/digital/drivers")
class DigitalDriverController {
    private final DigitalAccess access;
    private final DigitalDriverOperations operations;
    private final DigitalDriverExpenses expenses;

    DigitalDriverController(DigitalAccess access,DigitalDriverOperations operations,DigitalDriverExpenses expenses) {
        this.access=access;
        this.operations=operations;
        this.expenses=expenses;
    }

    @GetMapping
    Map<String,Object> workspace(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId) {
        return operations.workspace(scope(user,tenantId,branchId,"view"));
    }

    @GetMapping("/trips/{tripId}")
    Map<String,Object> trip(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId) {
        return operations.detail(scope(user,tenantId,branchId,"view"),tripId);
    }

    @PostMapping("/trips/{tripId}/actions")
    Map<String,Object> action(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@Valid @RequestBody Action input) {
        String permission=Set.of("CLOSE","RETURN_CLOSE").contains(input.action()) ? "approve" : "update";
        return operations.action(scope(user,tenantId,branchId,permission),tripId,input);
    }

    @PostMapping("/trips/{tripId}/inspections")
    Map<String,Object> inspect(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@Valid @RequestBody Inspection input) {
        return operations.inspection(scope(user,tenantId,branchId,"update"),tripId,input);
    }

    @PostMapping("/trips/{tripId}/incidents")
    Map<String,Object> incident(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@Valid @RequestBody Incident input) {
        return operations.incident(scope(user,tenantId,branchId,"create"),tripId,input);
    }

    @PostMapping("/trips/{tripId}/incidents/{id}/resolve")
    Map<String,Object> resolve(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@PathVariable UUID id,@Valid @RequestBody Resolution input) {
        return operations.resolveIncident(scope(user,tenantId,branchId,"approve"),tripId,id,input);
    }

    @PostMapping("/trips/{tripId}/messages")
    Map<String,Object> message(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@Valid @RequestBody Message input) {
        return operations.message(scope(user,tenantId,branchId,"create"),tripId,input);
    }

    @PostMapping(path="/trips/{tripId}/orders/{orderId}/proof",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String,Object> proof(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@PathVariable UUID orderId,@Valid @ModelAttribute PodInput input,
            @RequestParam(name="file",required=false) MultipartFile file) {
        return operations.proof(scope(user,tenantId,branchId,"update"),tripId,orderId,input,file);
    }

    @GetMapping("/trips/{tripId}/orders/{orderId}/proof")
    ResponseEntity<byte[]> proof(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@PathVariable UUID orderId) {
        return DigitalFiles.download(operations.download(scope(user,tenantId,branchId,"view"),tripId,orderId,true));
    }

    @GetMapping("/trips/{tripId}/documents/{id}")
    ResponseEntity<byte[]> document(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@PathVariable UUID id) {
        return DigitalFiles.download(operations.download(scope(user,tenantId,branchId,"view"),tripId,id,false));
    }

    @PostMapping(path="/trips/{tripId}/expenses",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String,Object> expense(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@Valid @ModelAttribute Expense input,@RequestParam(name="file",required=false) MultipartFile file) {
        return expenses.submit(scope(user,tenantId,branchId,"create"),tripId,input,file);
    }

    @PostMapping("/trips/{tripId}/expenses/{id}/review")
    Map<String,Object> reviewExpense(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@PathVariable UUID id,@Valid @RequestBody ExpenseReview input) {
        return expenses.review(user,scope(user,tenantId,branchId,"approve"),tripId,id,input);
    }

    @GetMapping("/trips/{tripId}/expenses/{id}/receipt")
    ResponseEntity<byte[]> receipt(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
            @PathVariable UUID tripId,@PathVariable UUID id) {
        return DigitalFiles.download(expenses.download(scope(user,tenantId,branchId,"view"),tripId,id));
    }

    private DigitalAccess.Scope scope(CurrentUser user,UUID tenantId,UUID branchId,String action) {
        return access.require(user,tenantId,branchId,action,"DRIVER");
    }
}
