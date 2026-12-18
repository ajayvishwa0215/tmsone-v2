package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportInputs.*;

import com.tmsone.platform.documents.DocumentDesignerService;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/transport")
public class TransportController {
    private final TenantAccess access;
    private final TransportService transport;
    private final TransportCatalog catalog;
    private final TransportPlanning planning;
    private final CarrierRecoveryService carrierRecovery;
    private final TransportTripDocument tripPrint;
    private final DocumentDesignerService documentDesigner;
    private final TransportOrderImport orderImport;
    private final BorderCheckpoints borders;
    private final MultimodalShipments multimodal;

    public TransportController(TenantAccess access, TransportService transport, TransportCatalog catalog, TransportPlanning planning,
            CarrierRecoveryService carrierRecovery, TransportTripDocument tripPrint, DocumentDesignerService documentDesigner,
            TransportOrderImport orderImport, BorderCheckpoints borders, MultimodalShipments multimodal) {
        this.access = access;
        this.transport = transport;
        this.catalog = catalog;
        this.planning = planning;
        this.carrierRecovery = carrierRecovery;
        this.tripPrint = tripPrint;
        this.documentDesigner = documentDesigner;
        this.orderImport = orderImport;
        this.borders = borders;
        this.multimodal = multimodal;
    }

    @GetMapping("/lookups")
    public Map<String, Object> lookups(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return catalog.lookups(scope(user, tenantId, branchId, "view"));
    }

    @PostMapping("/customers")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createCustomer(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody CustomerInput request) {
        var grants=access.grantsFor(user,tenantId).permissionKeys();
        access.requireBranchPermission(user,tenantId,branchId,grants.contains("transport.create")?"transport.create":"settings.configure");
        return catalog.createCustomer(new TransportScope(tenantId,branchId,user.id()), request);
    }

    @GetMapping("/customers")
    public List<Map<String,Object>> customers(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,
            @PathVariable UUID branchId) {
        access.requireBranchPermission(user,tenantId,branchId,"settings.view");
        return catalog.customers(new TransportScope(tenantId,branchId,user.id()),false);
    }

    @PutMapping("/customers/{customerId}")
    public Map<String,Object> updateCustomer(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,
            @PathVariable UUID branchId,@PathVariable UUID customerId,@Valid @RequestBody CustomerInput request) {
        access.requireBranchPermission(user,tenantId,branchId,"settings.configure");
        return catalog.saveCustomer(new TransportScope(tenantId,branchId,user.id()),customerId,request);
    }

    @PostMapping("/resources")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createResource(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody ResourceInput request) {
        return catalog.createResource(scope(user, tenantId, branchId, "create"), request);
    }

    @GetMapping("/orders")
    public List<Map<String, Object>> orders(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return catalog.orders(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/orders/{orderId}")
    public Map<String, Object> order(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId) {
        return catalog.order(scope(user, tenantId, branchId, "view"), orderId);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createOrder(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody OrderInput request) {
        return catalog.saveOrder(scope(user, tenantId, branchId, "create"), null, request);
    }

    @PostMapping(value = "/orders/import/review", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TransportOrderImport.Report reviewOrderImport(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file) {
        return orderImport.review(scope(user, tenantId, branchId, "create"), file);
    }

    @PostMapping(value = "/orders/import/drafts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TransportOrderImport.Report importOrders(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file) {
        return orderImport.createDrafts(scope(user, tenantId, branchId, "create"), file);
    }

    @GetMapping("/orders/import/excel/template.xlsx")
    public ResponseEntity<byte[]> orderExcelTemplate(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam(defaultValue="en") String locale) {
        scope(user,tenantId,branchId,"create");
        return orderImport.excelTemplate("ar".equals(locale));
    }

    @PostMapping(value="/orders/import/excel/review", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report reviewOrderExcel(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file) {
        return orderImport.reviewExcel(scope(user,tenantId,branchId,"create"),file);
    }

    @PostMapping(value="/orders/import/excel/commit", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExcelImport.Report importOrderExcel(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file) {
        return orderImport.createExcelDrafts(scope(user,tenantId,branchId,"create"),file);
    }

    @PutMapping("/orders/{orderId}")
    public Map<String, Object> updateOrder(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId, @Valid @RequestBody OrderInput request) {
        return catalog.saveOrder(scope(user, tenantId, branchId, "update"), orderId, request);
    }

    @PostMapping("/orders/{orderId}/actions")
    public Map<String, Object> actOnOrder(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId, @Valid @RequestBody ActionInput request) {
        return catalog.actOnOrder(scope(user, tenantId, branchId, "update"), orderId, request);
    }

    @GetMapping("/orders/{orderId}/tracking")
    public Map<String, Object> tracking(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId) {
        return transport.tracking(scope(user, tenantId, branchId, "view"), orderId);
    }

    @GetMapping("/orders/{orderId}/multimodal")
    public ResponseEntity<Map<String, Object>> multimodal(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId) {
        var shipment = multimodal.get(scope(user, tenantId, branchId, "view"), orderId);
        return shipment == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(shipment);
    }

    @PostMapping("/orders/{orderId}/multimodal")
    public Map<String, Object> planMultimodal(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId, @Valid @RequestBody MultimodalShipments.Plan request) {
        return multimodal.start(scope(user, tenantId, branchId, "dispatch"), orderId, request);
    }

    @PostMapping("/orders/{orderId}/multimodal/actions")
    public Map<String, Object> recordMultimodal(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID orderId, @Valid @RequestBody MultimodalShipments.Milestone request) {
        return multimodal.record(scope(user, tenantId, branchId, "dispatch"), orderId, request);
    }

    @GetMapping("/loads")
    public List<Map<String, Object>> loads(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return catalog.loads(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/loads/{loadId}")
    public Map<String, Object> load(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID loadId) {
        return catalog.load(scope(user, tenantId, branchId, "view"), loadId);
    }

    @PostMapping("/loads")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createLoad(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody LoadInput request) {
        return catalog.createLoad(scope(user, tenantId, branchId, "create"), request);
    }

    @PostMapping("/loads/{loadId}/actions")
    public Map<String, Object> actOnLoad(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID loadId, @Valid @RequestBody ActionInput request) {
        return catalog.actOnLoad(scope(user, tenantId, branchId, "update"), loadId, request);
    }

    @GetMapping("/trips")
    public List<Map<String, Object>> trips(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        return planning.trips(scope(user, tenantId, branchId, "view"));
    }

    @GetMapping("/trips/{tripId}")
    public Map<String, Object> trip(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId) {
        return planning.trip(scope(user, tenantId, branchId, "view"), tripId);
    }

    @GetMapping("/trips/{tripId}/border-checkpoints")
    public List<BorderCheckpoints.View> borderCheckpoints(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId) {
        return borders.read(scope(user, tenantId, branchId, "view"), tripId);
    }

    @PostMapping("/trips/{tripId}/border-checkpoints/{stopId}/actions")
    public BorderCheckpoints.View actOnBorderCheckpoint(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID stopId,
            @Valid @RequestBody BorderCheckpoints.Input request) {
        return borders.act(scope(user, tenantId, branchId, "dispatch"), tripId, stopId, request);
    }

    @GetMapping("/trips/{tripId}/pdf")
    public ResponseEntity<byte[]> tripSheetPdf(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @RequestParam(defaultValue = "en") String locale) {
        var record = tripPrint.read(user, tenantId, branchId, DocumentType.TRIP_SHEET, tripId, "ar".equals(locale));
        return documentDesigner.download(tenantId, branchId, DocumentType.TRIP_SHEET, record.customerId(),
            record.document(), record.values(), record.filename());
    }

    @PostMapping("/trips")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createTrip(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @Valid @RequestBody TripInput request) {
        return planning.saveTrip(scope(user, tenantId, branchId, "create"), null, request);
    }

    @PutMapping("/trips/{tripId}")
    public Map<String, Object> updateTrip(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @Valid @RequestBody TripInput request) {
        return planning.saveTrip(scope(user, tenantId, branchId, "update"), tripId, request);
    }

    @PutMapping("/trips/{tripId}/route")
    public Map<String, Object> saveRoute(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @Valid @RequestBody RouteInput request) {
        return planning.saveRoute(scope(user, tenantId, branchId, "update"), tripId, request);
    }

    @PostMapping("/trips/{tripId}/actions")
    public Map<String, Object> actOnTrip(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @Valid @RequestBody ActionInput request) {
        String permission = "DISPATCH".equals(request.action()) ? "dispatch" : "update";
        return transport.actOnTrip(scope(user, tenantId, branchId, permission), tripId, request);
    }

    @PostMapping(path = "/trips/{tripId}/orders/{orderId}/pod", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> savePod(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID orderId,
            @Valid @ModelAttribute PodInput request, @RequestParam(name = "file", required = false) MultipartFile file) {
        return transport.savePod(scope(user, tenantId, branchId, "update"), tripId, orderId, request, file);
    }

    @PostMapping("/trips/{tripId}/reassign")
    public Map<String, Object> reassign(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @Valid @RequestBody ReassignInput request) {
        return transport.reassign(scope(user, tenantId, branchId, "dispatch"), tripId, request);
    }

    @GetMapping("/trips/{tripId}/carrier-recoveries")
    public List<Map<String, Object>> carrierRecoveries(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId) {
        return carrierRecovery.history(user, scope(user, tenantId, branchId, "dispatch"), tripId);
    }

    @PostMapping("/trips/{tripId}/carrier-recoveries")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> requestCarrierRecovery(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @Valid @RequestBody CarrierRecoveryInput request) {
        return carrierRecovery.request(scope(user, tenantId, branchId, "dispatch"), tripId, request);
    }

    @PostMapping("/trips/{tripId}/carrier-recoveries/{recoveryId}/actions")
    public Map<String, Object> decideCarrierRecovery(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID recoveryId,
            @Valid @RequestBody CarrierRecoveryAction request) {
        return carrierRecovery.decide(user, scope(user, tenantId, branchId, "dispatch"), tripId, recoveryId, request);
    }

    @PostMapping("/trips/{tripId}/orders/{orderId}/handoffs")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> handoff(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID orderId,
            @Valid @RequestBody HandoffInput request) {
        return transport.handoff(scope(user, tenantId, branchId, "dispatch"), tripId, orderId, request);
    }

    @PostMapping("/trips/{tripId}/orders/{orderId}/consignment")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> startConsignment(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID orderId,
            @Valid @RequestBody StartConsignmentInput request) {
        return transport.startConsignment(scope(user, tenantId, branchId, "dispatch"), tripId, orderId, request);
    }

    @GetMapping("/trips/{tripId}/orders/{orderId}/pod")
    public ResponseEntity<byte[]> downloadPod(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID orderId) {
        return download(transport.downloadPod(scope(user, tenantId, branchId, "view"), tripId, orderId));
    }

    @GetMapping("/trips/{tripId}/orders/{orderId}/delivery-attempts/{proofId}/file")
    public ResponseEntity<byte[]> downloadPartialDelivery(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID orderId, @PathVariable UUID proofId) {
        return download(transport.downloadPartialDelivery(scope(user, tenantId, branchId, "view"), tripId, orderId, proofId));
    }

    @PostMapping(path = "/trips/{tripId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> attach(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @RequestParam("file") MultipartFile file,
            @RequestParam(name = "kind", defaultValue = "SUPPORTING") String kind) {
        return transport.attach(scope(user, tenantId, branchId, "update"), tripId, kind, file);
    }

    @GetMapping("/trips/{tripId}/documents/{documentId}")
    public ResponseEntity<byte[]> downloadDocument(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @PathVariable UUID tripId, @PathVariable UUID documentId) {
        return download(transport.downloadDocument(scope(user, tenantId, branchId, "view"), tripId, documentId));
    }

    private TransportScope scope(CurrentUser user, UUID tenantId, UUID branchId, String action) {
        access.requireBranchPermission(user, tenantId, branchId, "transport." + action);
        return new TransportScope(tenantId, branchId, user.id());
    }

    private ResponseEntity<byte[]> download(TransportService.Attachment attachment) {
        String disposition = ContentDisposition.attachment().filename(attachment.fileName(), StandardCharsets.UTF_8).build().toString();
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
            .header("X-Content-Type-Options", "nosniff")
            .contentType(MediaType.parseMediaType(attachment.contentType()))
            .body(attachment.bytes());
    }
}
