package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.WorkshopPartsInputs.*;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/fleet-care")
public class WorkshopPartsController {
    private final TenantAccess access;
    private final WorkshopService workshop;
    private final SparePartsService parts;
    private final OpeningStockExcel openingStock;

    public WorkshopPartsController(TenantAccess access, WorkshopService workshop, SparePartsService parts, OpeningStockExcel openingStock) {
        this.access = access;
        this.workshop = workshop;
        this.parts = parts;
        this.openingStock = openingStock;
    }

    @GetMapping("/workshop")
    public Map<String, Object> workshop(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return workshop.dashboard(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/workshop/jobs/{jobId:[0-9a-fA-F-]+}")
    public Map<String, Object> job(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                   @PathVariable UUID jobId, @RequestParam(defaultValue = "true") boolean includeMovements) {
        return workshop.detail(scope(user, tenantId, branchId, "view"), jobId, includeMovements);
    }

    @PostMapping("/workshop/jobs")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createJob(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                         @Valid @RequestBody JobInput request) {
        return workshop.createJob(scope(user, tenantId, branchId, "create"), request);
    }

    @PutMapping("/workshop/jobs/{jobId}")
    public Map<String, Object> editJob(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                       @PathVariable UUID jobId, @Valid @RequestBody JobInput request) {
        return workshop.editJob(scope(user, tenantId, branchId, "update"), jobId, request);
    }

    @PostMapping("/workshop/jobs/{jobId}/actions")
    public Map<String, Object> actOnJob(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                        @PathVariable UUID jobId, @Valid @RequestBody JobAction request) {
        return workshop.actOnJob(scope(user, tenantId, branchId, "update"), jobId, request);
    }

    @PostMapping("/workshop/breakdowns")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> reportBreakdown(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                                @Valid @RequestBody BreakdownInput request) {
        return workshop.reportBreakdown(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/workshop/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> schedule(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                        @Valid @RequestBody ServiceInput request) {
        return workshop.scheduleService(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/workshop/schedules/{scheduleId}/actions")
    public Map<String, Object> actOnSchedule(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                             @PathVariable UUID scheduleId, @Valid @RequestBody ScheduleAction request) {
        return workshop.actOnSchedule(scope(user, tenantId, branchId, "update"), scheduleId, request);
    }

    @GetMapping("/parts")
    public Map<String, Object> parts(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return parts.dashboard(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/parts/opening-stock/import/excel/template.xlsx")
    public ResponseEntity<byte[]> openingStockTemplate(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(defaultValue = "en") String locale) {
        scope(user, tenantId, branchId, "create");
        return openingStock.template("ar".equals(locale));
    }

    @PostMapping(value = "/parts/opening-stock/import/excel/review", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report reviewOpeningStock(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "en") String locale) {
        return openingStock.review(scope(user, tenantId, branchId, "create"), file, "ar".equals(locale));
    }

    @PostMapping(value = "/parts/opening-stock/import/excel/commit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report commitOpeningStock(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "en") String locale) {
        return openingStock.commit(scope(user, tenantId, branchId, "create"), file, "ar".equals(locale));
    }

    @PostMapping("/parts/stores")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createStore(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                           @Valid @RequestBody StoreInput request) {
        return parts.createStore(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/catalog")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createPart(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                          @Valid @RequestBody PartInput request) {
        return parts.savePart(scope(user, tenantId, branchId, "create"), null, request);
    }

    @PutMapping("/parts/catalog/{partId}")
    public Map<String, Object> editPart(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                        @PathVariable UUID partId, @Valid @RequestBody PartInput request) {
        return parts.savePart(scope(user, tenantId, branchId, "update"), partId, request);
    }

    @PostMapping("/parts/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> receipt(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                       @Valid @RequestBody ReceiptInput request) {
        return parts.receive(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/reservations")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> reserve(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                       @Valid @RequestBody ReservationInput request) {
        return parts.reserve(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/reservations/{reservationId}/release")
    public Map<String, Object> release(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                       @PathVariable UUID reservationId, @Valid @RequestBody(required = false) ReleaseInput request) {
        return parts.release(scope(user, tenantId, branchId, "update"), reservationId, request == null ? null : request.note());
    }

    @PostMapping("/parts/issues")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> issue(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                     @Valid @RequestBody IssueInput request) {
        return parts.issue(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/returns")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> returnPart(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                          @Valid @RequestBody ReturnInput request) {
        return parts.returnPart(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/supplier-returns")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> supplierReturn(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody SupplierReturnInput request) {
        return parts.returnToSupplier(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/purchase-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> purchaseRequest(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
                                               @PathVariable UUID branchId, @Valid @RequestBody PurchaseInput request) {
        return parts.createPurchase(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/parts/purchase-requests/{requestId}/actions")
    public Map<String, Object> actOnPurchase(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId,
                                             @PathVariable UUID requestId, @Valid @RequestBody PurchaseAction request) {
        return parts.actOnPurchase(scope(user, tenantId, branchId, "approve"), requestId, request);
    }

    @PostMapping("/parts/purchase-requests/{requestId}/po")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> issuePurchaseOrder(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID requestId, @Valid @RequestBody PurchaseOrderInput input) {
        return parts.issuePurchaseOrder(scope(user, tenantId, branchId, "approve"), requestId, input);
    }

    private WorkshopScope scope(CurrentUser actor, UUID tenantId, UUID branchId, String action) {
        access.requireBranchPermission(actor, tenantId, branchId, "fleet_care." + action);
        return new WorkshopScope(tenantId, branchId, actor.id());
    }

    public record ReleaseInput(@Size(max = 2000) String note) { }
}
