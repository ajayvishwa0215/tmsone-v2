package com.tmsone.platform.fleet;

import static com.tmsone.platform.documents.TmsOnePdf.bodyField;

import com.tmsone.platform.documents.DocumentSource;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.documents.TmsOnePdf;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
final class FleetPrintSource implements DocumentSource {
    private static final List<Field> JOB_FIELDS = DocumentSource.catalog(jobDocument(Map.of(), false),
        Map.ofEntries(Map.entry("odometerKm","NUMBER"), Map.entry("downtimeMinutes","NUMBER"), Map.entry("openedAt","DATETIME"),
            Map.entry("targetDate","DATE"), Map.entry("startedAt","DATETIME"), Map.entry("finishedAt","DATETIME"),
            Map.entry("estimatedLabour","MONEY"), Map.entry("estimatedParts","MONEY"), Map.entry("partsCost","MONEY"),
            Map.entry("actualLabour","MONEY"), Map.entry("actualOther","MONEY")),
        new Field("description","Work description","وصف العمل","TEXT"), new Field("notes","Workshop notes","ملاحظات الورشة","TEXT"),
        new Field("completionNote","Completion notes","ملاحظات الإنجاز","TEXT"));
    private static final List<Field> RECEIPT_FIELDS = DocumentSource.catalog(receiptDocument(Map.of(), "", false),
        Map.of("postedDate","DATE", "quantity","NUMBER", "unitCost","MONEY", "valueAmount","MONEY"),
        new Field("notes","Receipt notes","ملاحظات الاستلام","TEXT"));
    private static final List<Field> REQUEST_FIELDS = DocumentSource.catalog(requestDocument(Map.of(), false),
        Map.of("requestedAt","DATETIME", "requiredDate","DATE", "quantity","NUMBER", "received","NUMBER"),
        new Field("reason","Business reason","سبب الطلب","TEXT"), new Field("decisionNote","Approval notes","ملاحظات الموافقة","TEXT"));
    private static final List<Field> ORDER_FIELDS = DocumentSource.catalog(orderDocument(Map.of(), "", false),
        Map.of("orderedOn","DATE", "requiredDate","DATE", "quantity","NUMBER", "orderedUnitPrice","MONEY", "orderTotal","MONEY"));

    private final TenantAccess access;
    private final WorkshopService workshop;
    private final SparePartsService parts;
    private final WorkshopPartsStore store;

    FleetPrintSource(TenantAccess access, WorkshopService workshop, SparePartsService parts, WorkshopPartsStore store) {
        this.access = access;
        this.workshop = workshop;
        this.parts = parts;
        this.store = store;
    }

    @Override public Set<DocumentType> types() {
        return Set.of(DocumentType.JOB_CARD, DocumentType.GOODS_RECEIPT, DocumentType.PURCHASE_REQUEST, DocumentType.PURCHASE_ORDER);
    }

    @Override public List<Field> fields(DocumentType type) {
        return switch (type) {
            case JOB_CARD -> JOB_FIELDS;
            case GOODS_RECEIPT -> RECEIPT_FIELDS;
            case PURCHASE_REQUEST -> REQUEST_FIELDS;
            case PURCHASE_ORDER -> ORDER_FIELDS;
            default -> throw new IllegalArgumentException("Unsupported fleet document type");
        };
    }

    @Override public List<TmsOnePdf.BodySection> bodySections(DocumentType type) {
        return switch (type) {
            case JOB_CARD -> jobDocument(Map.of(), false).bodySections();
            case GOODS_RECEIPT -> receiptDocument(Map.of(), "", false).bodySections();
            case PURCHASE_REQUEST -> requestDocument(Map.of(), false).bodySections();
            case PURCHASE_ORDER -> orderDocument(Map.of(), "", false).bodySections();
            default -> throw new IllegalArgumentException("Unsupported fleet document type");
        };
    }

    @Override
    public List<RecordChoice> records(CurrentUser user, UUID tenant, UUID branch, DocumentType type, String search) {
        var scope = scope(user, tenant, branch);
        String select = switch (type) {
            case JOB_CARD -> """
                SELECT id,code AS reference,description,opened_at AS recorded FROM fleet_work_orders
                WHERE tenant_id=:tenant AND branch_id=:branch
                """;
            case GOODS_RECEIPT -> """
                SELECT m.id,m.receipt_number AS reference,
                       concat_ws(' · ', p.sku, m.supplier, m.purchase_order) AS description,m.created_at AS recorded
                FROM fleet_stock_movements m
                JOIN fleet_stock_balances a ON (a.tenant_id,a.branch_id,a.id)=(m.tenant_id,m.branch_id,m.balance_id)
                JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(a.tenant_id,a.branch_id,a.part_id)
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.movement_type='RECEIPT'
                """;
            case PURCHASE_REQUEST, PURCHASE_ORDER -> {
                boolean order = type == DocumentType.PURCHASE_ORDER;
                yield """
                    SELECT x.id,x.%s AS reference,concat_ws(' · ',p.sku,p.description,x.%s) AS description,x.requested_at AS recorded
                    FROM fleet_parts_purchase_requests x
                    JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(x.tenant_id,x.branch_id,x.part_id)
                    WHERE x.tenant_id=:tenant AND x.branch_id=:branch%s
                    """.formatted(order ? "purchase_order_no" : "code", order ? "ordered_supplier" : "suggested_supplier",
                        order ? " AND x.purchase_order_no IS NOT NULL" : "");
            }
            default -> throw new IllegalArgumentException("Unsupported fleet document type");
        };
        return DocumentSource.choices(store.list(scope, """
            SELECT id,reference,description FROM (%s) c
            WHERE strpos(lower(concat_ws(' ',reference,description)),lower(:term))>0
            ORDER BY recorded DESC,reference DESC LIMIT 60
            """.formatted(select), "term", DocumentSource.searchTerm(search)));
    }

    @Override
    public PrintRecord read(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID id, boolean arabic) {
        var scope = scope(user, tenant, branch);
        return switch (type) {
            case JOB_CARD -> jobCard(scope, id, arabic);
            case GOODS_RECEIPT -> receipt(scope, id, arabic);
            case PURCHASE_REQUEST -> purchaseRequest(scope, id, arabic);
            case PURCHASE_ORDER -> purchaseOrder(scope, id, arabic);
            default -> throw new IllegalArgumentException("Unsupported fleet document type");
        };
    }

    private PrintRecord jobCard(WorkshopScope scope, UUID id, boolean arabic) {
        var job = workshop.detail(scope, id);
        job.putAll(organization(scope));
        return new PrintRecord(jobDocument(job, arabic), job, null, "tmsOne.ai-job-" + job.get("code") + ".pdf");
    }

    private static TmsOnePdf.Document jobDocument(Map<String,Object> job, boolean arabic) {
        return TmsOnePdf.document(arabic, false, "Workshop job card", "بطاقة عمل الورشة", job.get("code"))
            .bodyDetails("jobDetails", "Job card details", "تفاصيل بطاقة العمل", job,
                bodyField("tenantName", "Company", "الشركة"), bodyField("branchName", "Branch", "الفرع"),
                bodyField("vehicleCode", "Vehicle registration", "رقم تسجيل المركبة", true, true), bodyField("vehicleName", "Vehicle", "المركبة"),
                bodyField("category", "Work category", "نوع العمل"), bodyField("status", "Status", "الحالة"),
                bodyField("priority", "Priority", "الأولوية"), bodyField("odometerKm", "Odometer (km)", "عداد المسافة (كم)"),
                bodyField("workshop", "Workshop", "الورشة"), bodyField("bay", "Service bay", "مكان الصيانة"),
                bodyField("mechanic", "Technician", "الفني"), bodyField("reportedBy", "Reported by", "مقدم البلاغ"),
                bodyField("openedAt", "Opened", "وقت الفتح"), bodyField("targetDate", "Target date", "التاريخ المستهدف"),
                bodyField("startedAt", "Started", "وقت البدء"), bodyField("finishedAt", "Completed", "وقت الإنجاز"),
                bodyField("tripReference", "Trip", "الرحلة"), bodyField("downtimeMinutes", "Downtime (min)", "التوقف (دقيقة)"))
            .note("Work description", "وصف العمل", job.get("description"))
            .note("Workshop notes", "ملاحظات الورشة", job.get("notes"))
            .note("Completion notes", "ملاحظات الإنجاز", job.get("completionNote"))
            .bodyDetails("jobCosts", "Workshop costs", "تكاليف الورشة", job,
                bodyField("currency", "Cost currency", "عملة التكلفة"),
                bodyField("estimatedLabour", "Estimated labour", "أجور العمل المقدرة"),
                bodyField("estimatedParts", "Estimated parts cost", "تكلفة القطع المقدرة"),
                bodyField("partsCost", "Actual parts cost", "تكلفة القطع الفعلية"),
                bodyField("actualLabour", "Actual labour", "أجور العمل الفعلية"),
                bodyField("actualOther", "Other actual costs", "التكاليف الفعلية الأخرى"))
            .bodyRecords("partsMovements", "Parts movements", "حركات قطع الغيار", TmsOnePdf.records(job, "movements"),
                bodyField("postedDate", "Date", "التاريخ"), bodyField("movementType", "Movement", "الحركة"),
                bodyField("sku", "Part", "القطعة", true, true), bodyField("quantity", "Quantity", "الكمية"),
                bodyField("valueAmount", "Value", "القيمة"))
            .bodyRecords("workHistory", "Work history", "سجل العمل", TmsOnePdf.records(job, "events"),
                bodyField("occurredAt", "Recorded", "الوقت"), bodyField("action", "Action", "الإجراء", true, true),
                bodyField("actor", "User", "المستخدم"), bodyField("note", "Notes", "الملاحظات"));
    }

    private PrintRecord receipt(WorkshopScope scope, UUID id, boolean arabic) {
        var movement = parts.movement(scope, id);
        if (!"RECEIPT".equals(movement.get("movementType"))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Goods receipt not found");
        }
        movement.putAll(organization(scope));
        Object requestId = movement.get("requestId");
        if (requestId instanceof UUID purchaseId) {
            var request = parts.purchase(scope, purchaseId);
            movement.put("purchaseRequestCode", request.get("code"));
            if (request.get("orderedCurrency") != null) movement.put("currency", request.get("orderedCurrency"));
        }
        String receiptNumber = (String) movement.get("receiptNumber");
        return new PrintRecord(receiptDocument(movement, receiptNumber, arabic), movement, null, "tmsOne.ai-" + receiptNumber + ".pdf");
    }

    private static TmsOnePdf.Document receiptDocument(Map<String,Object> movement, String receiptNumber, boolean arabic) {
        return TmsOnePdf.document(arabic, false, "Goods receipt note", "إشعار استلام البضائع", receiptNumber)
            .bodyDetails("receiptDetails", "Receipt details", "تفاصيل الاستلام", movement,
                bodyField("tenantName", "Receiving company", "الشركة المستلمة"), bodyField("branchName", "Branch", "الفرع"),
                bodyField("postedDate", "Receipt date", "تاريخ الاستلام"), bodyField("supplier", "Supplier", "المورد"),
                bodyField("storeName", "Store", "المخزن"), bodyField("bin", "Bin", "مكان التخزين"),
                bodyField("purchaseOrder", "Purchase order", "أمر الشراء"), bodyField("purchaseRequestCode", "Purchase request", "طلب الشراء"),
                bodyField("sku", "Part number", "رقم القطعة", true, true), bodyField("partDescription", "Part description", "وصف القطعة"),
                bodyField("batchSerial", "Batch / serial number", "الدفعة / الرقم التسلسلي"),
                bodyField("quantity", "Quantity received", "الكمية المستلمة", true, true), bodyField("currency", "Currency", "العملة"),
                bodyField("unitCost", "Unit cost", "تكلفة الوحدة"), bodyField("valueAmount", "Received value", "قيمة الاستلام"))
            .note("Receipt notes", "ملاحظات الاستلام", movement.get("notes"));
    }

    private PrintRecord purchaseRequest(WorkshopScope scope, UUID id, boolean arabic) {
        var request = parts.purchase(scope, id);
        request.putAll(organization(scope));
        return new PrintRecord(requestDocument(request, arabic), request, null, "tmsOne.ai-" + request.get("code") + ".pdf");
    }

    private static TmsOnePdf.Document requestDocument(Map<String,Object> request, boolean arabic) {
        return TmsOnePdf.document(arabic, false, "Parts purchase request", "طلب شراء قطع الغيار", request.get("code"))
            .bodyDetails("requestDetails", "Request details", "تفاصيل الطلب", request,
                bodyField("tenantName", "Company", "الشركة"), bodyField("branchName", "Branch", "الفرع"),
                bodyField("requester", "Requested by", "مقدم الطلب"), bodyField("requestedAt", "Requested on", "تاريخ الطلب"),
                bodyField("requiredDate", "Required date", "تاريخ الحاجة"), bodyField("status", "Status", "الحالة"),
                bodyField("storeName", "Receiving store", "مخزن الاستلام"), bodyField("jobCode", "Job card", "بطاقة العمل"),
                bodyField("suggestedSupplier", "Suggested supplier", "المورد المقترح"), bodyField("purchaseOrderNo", "Issued PO", "أمر الشراء الصادر"),
                bodyField("sku", "Part number", "رقم القطعة", true, true), bodyField("description", "Part description", "وصف القطعة"),
                bodyField("specification", "Specification", "المواصفات"), bodyField("quantity", "Quantity requested", "الكمية المطلوبة", true, true),
                bodyField("received", "Quantity received", "الكمية المستلمة"), bodyField("decider", "Reviewed by", "المراجع"))
            .note("Business reason", "سبب الطلب", request.get("reason"))
            .note("Approval notes", "ملاحظات الموافقة", request.get("decisionNote"));
    }

    private PrintRecord purchaseOrder(WorkshopScope scope, UUID id, boolean arabic) {
        var request = parts.purchase(scope, id);
        Object number = request.get("purchaseOrderNo");
        if (number == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Purchase order has not been issued");
        var order = new LinkedHashMap<>(request);
        order.putAll(organization(scope));
        var quantity = (BigDecimal) order.get("quantity");
        var unitPrice = (BigDecimal) order.get("orderedUnitPrice");
        int decimals = ((Number) order.get("moneyDecimals")).intValue();
        order.put("orderTotal", unitPrice.multiply(quantity).setScale(decimals, RoundingMode.HALF_UP));
        order.put("currency", order.get("orderedCurrency"));
        return new PrintRecord(orderDocument(order, number, arabic), order, null, "tmsOne.ai-" + number + ".pdf");
    }

    private static TmsOnePdf.Document orderDocument(Map<String,Object> order, Object number, boolean arabic) {
        boolean cancelled = "CANCELLED".equals(order.get("status"));
        return TmsOnePdf.document(arabic, false,
                cancelled ? "Cancelled parts purchase order" : "Parts purchase order",
                cancelled ? "أمر شراء قطع الغيار ملغى" : "أمر شراء قطع الغيار", number)
            .bodyDetails("orderDetails", "Purchase order details", "تفاصيل أمر الشراء", order,
                bodyField("tenantName", "Buyer", "المشتري"), bodyField("branchName", "Receiving branch", "فرع الاستلام"),
                bodyField("orderedSupplier", "Supplier", "المورد", true, true), bodyField("orderedOn", "Issued on", "تاريخ الإصدار"),
                bodyField("code", "Purchase request", "طلب الشراء"), bodyField("requiredDate", "Required delivery", "موعد التسليم المطلوب"),
                bodyField("storeName", "Deliver to store", "مخزن التسليم"), bodyField("orderedCurrency", "Currency", "العملة", true, true),
                bodyField("sku", "Part number", "رقم القطعة", true, true), bodyField("description", "Part description", "وصف القطعة"),
                bodyField("specification", "Specification", "المواصفات"), bodyField("quantity", "Ordered quantity", "الكمية المطلوبة", true, true),
                bodyField("orderedUnitPrice", "Unit price", "سعر الوحدة"), bodyField("orderTotal", "Order subtotal", "المجموع الفرعي لأمر الشراء", true, true),
                bodyField("status", "Order status", "حالة الأمر"), bodyField("jobCode", "Job card", "بطاقة العمل", false, false),
                bodyField("requestedAt", "Requested on", "تاريخ الطلب", false, false));
    }

    private WorkshopScope scope(CurrentUser user, UUID tenantId, UUID branchId) {
        access.requireBranchPermission(user, tenantId, branchId, "fleet_care.view");
        return new WorkshopScope(tenantId, branchId, user.id());
    }

    private Map<String,Object> organization(WorkshopScope scope) {
        return store.get(scope, """
            SELECT t.name AS tenant_name,t.currency,t.money_decimals,b.name AS branch_name
            FROM tenants t JOIN branches b ON b.tenant_id=t.id
            WHERE t.id=:tenant AND b.id=:branch
            """, "Branch");
    }
}
