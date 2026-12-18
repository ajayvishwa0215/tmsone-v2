package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.WorkshopPartsInputs.*;
import static com.tmsone.platform.fleet.WorkshopPartsStore.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SparePartsService {
    private static final String STOCK_SELECT = """
        SELECT a.*,p.sku,p.description,p.unit,p.reorder_level,s.name AS store_name,
               a.on_hand - a.reserved AS available, a.on_hand * a.unit_cost AS stock_value
        FROM fleet_stock_balances a
        JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(a.tenant_id,a.branch_id,a.part_id)
        JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(a.tenant_id,a.branch_id,a.store_id)
        WHERE a.tenant_id = :tenant AND a.branch_id = :branch
        """;

    private static final String RESERVATION_SELECT = """
        SELECT a.*,p.sku,p.description,s.name AS store_name,b.bin,j.code AS job_code
        FROM fleet_part_reservations a
        JOIN fleet_stock_balances b ON (b.tenant_id,b.branch_id,b.id)=(a.tenant_id,a.branch_id,a.balance_id)
        JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(b.tenant_id,b.branch_id,b.part_id)
        JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(b.tenant_id,b.branch_id,b.store_id)
        JOIN fleet_work_orders j ON (j.tenant_id,j.branch_id,j.id)=(a.tenant_id,a.branch_id,a.job_id)
        WHERE a.tenant_id = :tenant AND a.branch_id = :branch
        """;

    private static final String PURCHASE_SELECT = """
        SELECT x.*,p.sku,p.description,p.specification,p.unit,s.name AS store_name,j.code AS job_code,
            requested.display_name AS requester, decided.display_name AS decider
        FROM fleet_parts_purchase_requests x
        JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(x.tenant_id,x.branch_id,x.part_id)
        JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(x.tenant_id,x.branch_id,x.store_id)
        LEFT JOIN fleet_work_orders j ON (j.tenant_id,j.branch_id,j.id)=(x.tenant_id,x.branch_id,x.job_id)
        JOIN app_users requested ON requested.id=x.requested_by
        LEFT JOIN app_users decided ON decided.id=x.decided_by
        WHERE x.tenant_id = :tenant AND x.branch_id = :branch
        """;

    private static final String RETURNABLE_ISSUES = """
        SELECT m.id, m.job_id, m.quantity, m.unit_cost, m.posted_date, m.value_amount,
            a.id AS balance_id, a.part_id, a.store_id, a.bin, p.sku, p.description,
            j.code AS job_code, j.vehicle_id, r.code AS vehicle_code,
            m.quantity - COALESCE(x.returned, 0) AS remaining,
            COALESCE(x.usable, 0) AS usable_returned, COALESCE(x.credited, 0) AS credited
        FROM fleet_stock_movements m
        JOIN fleet_stock_balances a ON (a.tenant_id,a.branch_id,a.id)=(m.tenant_id,m.branch_id,m.balance_id)
        JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(a.tenant_id,a.branch_id,a.part_id)
        JOIN fleet_work_orders j ON (j.tenant_id,j.branch_id,j.id)=(m.tenant_id,m.branch_id,m.job_id)
        JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(j.tenant_id,j.branch_id,j.vehicle_id)
        LEFT JOIN LATERAL (
            SELECT sum(k.quantity) AS returned,
                sum(k.quantity) FILTER (WHERE k.movement_type='RETURN') AS usable,
                sum(k.value_amount) FILTER (WHERE k.movement_type='RETURN') AS credited
            FROM fleet_stock_movements k WHERE (k.tenant_id,k.branch_id,k.origin_issue_id) = (m.tenant_id,m.branch_id,m.id)
        ) x ON true
        WHERE m.tenant_id = :tenant AND m.branch_id = :branch AND m.movement_type='ISSUE'
        """;

    private static final String RETURNABLE_RECEIPTS = """
        SELECT m.id,m.balance_id,m.receipt_number,m.supplier,m.purchase_order,m.batch_serial,m.request_id,
            m.posted_date,m.unit_cost,p.sku,p.description,a.bin,s.name AS store_name,
            least(a.on_hand-a.reserved,m.quantity-coalesce(x.returned,0)) AS remaining,
            a.unit_cost AS stock_unit_cost
        FROM fleet_stock_movements m
        JOIN fleet_stock_balances a ON (a.tenant_id,a.branch_id,a.id)=(m.tenant_id,m.branch_id,m.balance_id)
        JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(a.tenant_id,a.branch_id,a.part_id)
        JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(a.tenant_id,a.branch_id,a.store_id)
        LEFT JOIN LATERAL (
            SELECT sum(r.quantity) AS returned FROM fleet_stock_movements r
            WHERE (r.tenant_id,r.branch_id,r.origin_receipt_id)=(m.tenant_id,m.branch_id,m.id)
        ) x ON true
        WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.movement_type='RECEIPT' AND m.supplier IS NOT NULL
        """;

    private final WorkshopPartsStore store;
    private final FleetCostLedger costs;
    private final com.tmsone.platform.settings.OperatingSettings settings;

    SparePartsService(WorkshopPartsStore store, FleetCostLedger costs, com.tmsone.platform.settings.OperatingSettings settings) {
        this.store = store;
        this.costs = costs;
        this.settings = settings;
    }

    Map<String, Object> dashboard(WorkshopScope scope) {
        var dashboard = new LinkedHashMap<>(Map.of(
            "currency", store.currency(scope),
            "businessDate", store.today(scope),
            "stores", store.list(scope, "SELECT id,code,name FROM fleet_stores WHERE tenant_id=:tenant AND branch_id=:branch ORDER BY name"),
            "parts", store.list(scope, """
                SELECT p.*,t.name AS part_type_name,COALESCE(x.available,0) AS available,COALESCE(x.stock_value,0) AS stock_value,
                       COALESCE(x.available,0) < p.reorder_level AS below_reorder
                FROM fleet_spare_parts p LEFT JOIN LATERAL (
                    SELECT sum(a.on_hand - a.reserved) AS available, sum(a.on_hand * a.unit_cost) AS stock_value
                    FROM fleet_stock_balances a
                    WHERE (a.tenant_id,a.branch_id,a.part_id)=(p.tenant_id,p.branch_id,p.id)
                ) x ON true
                LEFT JOIN master_data_records t ON (t.tenant_id,t.branch_id,t.id)=(p.tenant_id,p.branch_id,p.part_type_id)
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch ORDER BY p.sku
                """),
            "stock", store.list(scope, STOCK_SELECT + " ORDER BY p.sku,s.name,a.bin"),
            "jobs", store.list(scope, """
                SELECT j.id,j.code,j.description,j.status,r.id AS vehicle_id,r.code AS vehicle_code
                FROM fleet_work_orders j JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(j.tenant_id,j.branch_id,j.vehicle_id)
                WHERE j.tenant_id=:tenant AND j.branch_id=:branch AND j.status NOT IN ('COMPLETED','CANCELLED') ORDER BY j.opened_at DESC
                """),
            "reservations", store.list(scope, RESERVATION_SELECT + " AND a.status='ACTIVE' ORDER BY j.code,p.sku"),
            "returnableIssues", store.list(scope, RETURNABLE_ISSUES + " AND m.quantity > COALESCE(x.returned, 0) ORDER BY m.posted_date DESC"),
            "movements", store.list(scope, MOVEMENT_SELECT + " ORDER BY m.posted_date DESC,m.created_at DESC LIMIT 300"),
            "purchaseRequests", store.list(scope, PURCHASE_SELECT + " ORDER BY x.requested_at DESC")));
        dashboard.put("partTypes", store.list(scope, """
            SELECT id,code,name,active FROM master_data_records
            WHERE tenant_id=:tenant AND branch_id=:branch AND kind='PART_TYPE' ORDER BY code
            """));
        dashboard.put("returnableReceipts", store.list(scope, RETURNABLE_RECEIPTS + """
            AND least(a.on_hand-a.reserved,m.quantity-coalesce(x.returned,0))>0
            ORDER BY m.posted_date DESC,m.created_at DESC
            """));
        dashboard.put("issuesThisMonth", store.get(scope, """
            SELECT count(*) AS issues FROM fleet_stock_movements
            WHERE tenant_id=:tenant AND branch_id=:branch AND movement_type='ISSUE'
                AND posted_date >= :monthStart AND posted_date <= :today
            """, "Monthly issues", "monthStart", store.today(scope).withDayOfMonth(1), "today", store.today(scope)).get("issues"));
        return dashboard;
    }

    @Transactional
    public Map<String, Object> createStore(WorkshopScope scope, StoreInput request) {
        store.lockBranch(scope);
        UUID storeId;
        try {
            storeId = store.insert(scope, """
                INSERT INTO fleet_stores(tenant_id,branch_id,code,name)
                VALUES(:tenant,:branch,:code,:name) RETURNING id
                """, "code", code(request.code()), "name", clean(request.name()));
        } catch (DuplicateKeyException error) {
            throw conflict("A store with this code already exists in the branch");
        }
        store.audit(scope, "fleet.store.created", "fleet_store", storeId);
        return stockStore(scope, storeId);
    }

    @Transactional
    public Map<String, Object> savePart(WorkshopScope scope, UUID partId, PartInput request) {
        store.lockBranch(scope);
        boolean clearPartType = Boolean.TRUE.equals(request.clearPartType());
        if (request.partTypeId() != null && clearPartType) throw invalid("Select one part type or clear the existing part type");
        var current = partId == null ? null : part(scope, partId);
        if (request.partTypeId() != null && (current == null || !request.partTypeId().equals(current.get("partTypeId")))) {
            store.get(scope, """
                SELECT id FROM master_data_records
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND kind='PART_TYPE' AND active
                """, "Part type", "id", request.partTypeId());
        }
        if (partId == null) {
            partId = insertPart(scope, request.sku(), request.description(), request.specification(), request.unit(), request.reorderLevel());
            if (request.partTypeId() != null) {
                store.update(scope, """
                    UPDATE fleet_spare_parts SET part_type_id=:type WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                    """, "type", request.partTypeId(), "id", partId);
            }
        } else {
            if (!code(request.sku()).equals(text(current, "sku"))) {
                throw invalid("The SKU of an existing part cannot be changed");
            }
            store.update(scope, """
                UPDATE fleet_spare_parts SET description=:description,specification=:specification,unit=:unit,reorder_level=:level,
                    part_type_id=CASE WHEN :clear THEN NULL ELSE coalesce(:type,part_type_id) END
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                """, "id", partId, "description", clean(request.description()), "specification", clean(request.specification()),
                "unit", code(request.unit()), "level", request.reorderLevel(), "type", request.partTypeId(),
                "clear", clearPartType);
        }
        store.audit(scope, current == null ? "fleet.part.created" : "fleet.part.updated", "fleet_spare_part", partId);
        return part(scope, partId);
    }

    @Transactional
    public Map<String, Object> receive(WorkshopScope scope, ReceiptInput request) {
        store.lockBranch(scope);
        noFuture(scope, request.receivedDate());
        stockStore(scope, request.storeId());
        UUID partId;
        Map<String, Object> purchase = null;
        String supplier = clean(request.supplier());
        String purchaseOrder = clean(request.purchaseOrder());
        if (request.requestId() != null) {
            purchase = purchase(scope, request.requestId());
            if (!Set.of("APPROVED", "PART_RECEIVED").contains(text(purchase, "status"))) {
                throw conflict("Select an approved purchase request with remaining stock");
            }
            partId = id(purchase, "partId");
            if ((request.partId() != null && !request.partId().equals(partId)) || !request.storeId().equals(id(purchase, "storeId"))) {
                throw invalid("Receipt part and store must match the purchase request");
            }
            requireWithin(request.quantity(), number(purchase, "quantity").subtract(number(purchase, "received")), "purchase quantity remaining");
            if (purchase.get("purchaseOrderNo") != null) {
                if (request.unitCost().compareTo(number(purchase, "orderedUnitPrice")) != 0) {
                    throw invalid("Receipt unit cost must match the issued purchase order");
                }
                if (request.receivedDate().isBefore((LocalDate) purchase.get("orderedOn"))) {
                    throw invalid("Receipt date cannot precede the purchase order");
                }
                supplier = text(purchase, "orderedSupplier");
                purchaseOrder = text(purchase, "purchaseOrderNo");
            }
        } else {
            partId = resolvePart(scope, request.partId(), request.sku(), request.description(), request.specification(), request.reorderLevel());
        }
        if (purchaseOrder != null && (purchase == null || purchase.get("purchaseOrderNo") == null)
                && !store.list(scope, """
                    SELECT id FROM fleet_parts_purchase_requests
                    WHERE tenant_id=:tenant AND branch_id=:branch AND purchase_order_no=upper(:number)
                    """, "number", purchaseOrder).isEmpty()) {
            throw invalid("Select the linked purchase order to receive stock against an issued tmsOne.ai order");
        }
        UUID balanceId = postInbound(scope, partId, request.storeId(), request.bin(), request.quantity(), request.unitCost(), false);
        UUID movementId = postMovement(scope, new Movement(balanceId, purchase == null ? null : id(purchase, "jobId"), "RECEIPT",
            request.quantity(), request.unitCost(), value(request.quantity(), request.unitCost()), request.receivedDate(),
            supplier, purchaseOrder, clean(request.batchSerial()), null,
            null, null, request.requestId(), null, clean(request.notes())));
        if (purchase != null) {
            store.update(scope, """
                UPDATE fleet_parts_purchase_requests SET received=received + :quantity,
                    status=CASE WHEN received + :quantity = quantity THEN 'RECEIVED' ELSE 'PART_RECEIVED' END
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                """, "quantity", request.quantity(), "id", request.requestId());
            store.audit(scope, "fleet.purchase.receipt", "fleet_parts_purchase_request", request.requestId());
        }
        return movement(scope, movementId);
    }

    UUID postOpeningStock(WorkshopScope scope, UUID partId, UUID storeId, String bin, BigDecimal quantity,
            BigDecimal unitCost, LocalDate date, String notes) {
        UUID balanceId;
        try {
            balanceId = store.insert(scope, """
                INSERT INTO fleet_stock_balances(tenant_id,branch_id,part_id,store_id,bin,on_hand,unit_cost)
                VALUES(:tenant,:branch,:part,:store,:bin,:quantity,:unitCost) RETURNING id
                """, "part", partId, "store", storeId, "bin", code(bin), "quantity", quantity, "unitCost", unitCost);
        } catch (DuplicateKeyException error) {
            throw conflict("The spare part already has a stock balance in this store and bin");
        }
        return postMovement(scope, basic(balanceId, null, "OPENING_STOCK", quantity, unitCost,
            value(quantity, unitCost), date, null, notes));
    }

    @Transactional
    public Map<String, Object> reserve(WorkshopScope scope, ReservationInput request) {
        store.lockBranch(scope);
        store.openJob(scope, request.jobId());
        var stock = balance(scope, request.balanceId());
        requireWithin(request.quantity(), number(stock, "available"), "available stock");
        UUID reservationId = store.insert(scope, """
            INSERT INTO fleet_part_reservations(tenant_id,branch_id,balance_id,job_id,quantity,remaining)
            VALUES(:tenant,:branch,:balance,:job,:quantity,:quantity) RETURNING id
            """, "balance", request.balanceId(), "job", request.jobId(), "quantity", request.quantity());
        adjustStock(scope, request.balanceId(), BigDecimal.ZERO, request.quantity());
        postMovement(scope, basic(request.balanceId(), request.jobId(), "RESERVE", request.quantity(), number(stock, "unitCost"),
            BigDecimal.ZERO, store.today(scope), reservationId, request.notes()));
        return reservation(scope, reservationId);
    }

    @Transactional
    public Map<String, Object> release(WorkshopScope scope, UUID reservationId, String note) {
        store.lockBranch(scope);
        var reserved = reservation(scope, reservationId);
        if (!"ACTIVE".equals(text(reserved, "status"))) {
            throw conflict("Only active stock reservations can be released");
        }
        releaseReservation(scope, reserved, note);
        return reservation(scope, reservationId);
    }

    void releaseJobReservations(WorkshopScope scope, UUID jobId) {
        for (var reserved : store.list(scope, RESERVATION_SELECT + " AND a.job_id=:id AND a.status='ACTIVE' ORDER BY a.balance_id", "id", jobId)) {
            releaseReservation(scope, reserved, "Reservation released when the job finished");
        }
    }

    void requireNoOutstandingIssues(WorkshopScope scope, UUID jobId) {
        var outstanding = store.list(scope, RETURNABLE_ISSUES + " AND m.job_id=:id AND m.quantity > COALESCE(x.usable, 0) LIMIT 1", "id", jobId);
        if (!outstanding.isEmpty()) {
            throw conflict("Return all issued parts before cancelling this job, or complete the job to keep the parts charged");
        }
    }

    @Transactional
    public Map<String, Object> issue(WorkshopScope scope, IssueInput request) {
        store.lockBranch(scope);
        noFuture(scope, request.issueDate());
        var job = store.openJob(scope, request.jobId());
        UUID balanceId = request.balanceId();
        BigDecimal reservedDelta = BigDecimal.ZERO;
        if (request.reservationId() != null) {
            var reserved = reservation(scope, request.reservationId());
            if (!"ACTIVE".equals(text(reserved, "status")) || !request.jobId().equals(id(reserved, "jobId"))) {
                throw invalid("Select an active reservation for this job card");
            }
            if (balanceId != null && !balanceId.equals(id(reserved, "balanceId"))) {
                throw invalid("The selected store bin does not match the reservation");
            }
            balanceId = id(reserved, "balanceId");
            requireWithin(request.quantity(), number(reserved, "remaining"), "reserved quantity remaining");
            reservedDelta = request.quantity().negate();
            store.update(scope, """
                UPDATE fleet_part_reservations SET remaining=remaining - :quantity,
                    status=CASE WHEN remaining = :quantity THEN 'FULFILLED' ELSE 'ACTIVE' END
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
                """, "quantity", request.quantity(), "id", request.reservationId());
        }
        if (balanceId == null) {
            throw invalid("Select an available store bin or a reservation");
        }
        var stock = balance(scope, balanceId);
        if (request.reservationId() == null) {
            requireWithin(request.quantity(), number(stock, "available"), "available stock");
        }
        BigDecimal unitCost = number(stock, "unitCost");
        BigDecimal issuedValue = value(request.quantity(), unitCost);
        adjustStock(scope, balanceId, request.quantity().negate(), reservedDelta);
        UUID movementId = postMovement(scope, new Movement(balanceId, request.jobId(), "ISSUE", request.quantity(), unitCost,
            issuedValue, request.issueDate(), null, null, null, clean(request.mechanic()), null, request.reservationId(), null,
            null, clean(request.notes())));
        postCost(scope, job, "PART_ISSUE", movementId, request.issueDate(), issuedValue);
        return movement(scope, movementId);
    }

    @Transactional
    public Map<String, Object> returnPart(WorkshopScope scope, ReturnInput request) {
        store.lockBranch(scope);
        noFuture(scope, request.returnDate());
        stockStore(scope, request.storeId());
        var issue = store.get(scope, RETURNABLE_ISSUES + " AND m.id=:id", "Original part issue", "id", request.issueId());
        if (request.returnDate().isBefore((LocalDate) issue.get("postedDate"))) {
            throw invalid("A return cannot be dated before the original issue");
        }
        requireWithin(request.quantity(), number(issue, "remaining"), "quantity still returnable");
        boolean quarantine = Set.of("DAMAGED", "WARRANTY").contains(request.condition());
        BigDecimal originalUnitCost = number(issue, "unitCost");
        BigDecimal credit = quarantine ? BigDecimal.ZERO
            : value(number(issue, "usableReturned").add(request.quantity()), originalUnitCost).subtract(number(issue, "credited"));
        UUID balanceId = postInbound(scope, id(issue, "partId"), request.storeId(), request.bin(), request.quantity(), originalUnitCost, quarantine);
        UUID movementId = postMovement(scope, new Movement(balanceId, id(issue, "jobId"), quarantine ? "QUARANTINE" : "RETURN",
            request.quantity(), originalUnitCost, credit, request.returnDate(), null, null, null, null,
            request.issueId(), null, null, request.condition(), clean(request.reason())));
        var job = store.get(scope, JOB_SELECT + " AND j.id=:id", "Job card", "id", id(issue, "jobId"));
        postCost(scope, job, "PART_RETURN", movementId, request.returnDate(), credit.negate());
        return movement(scope, movementId);
    }

    @Transactional
    public Map<String, Object> returnToSupplier(WorkshopScope scope, SupplierReturnInput request) {
        store.lockBranch(scope);
        var existing = store.list(scope, MOVEMENT_SELECT + " AND m.return_request_key=:key", "key", request.requestKey());
        if (!existing.isEmpty()) {
            var previous = existing.getFirst();
            if (!request.receiptId().equals(id(previous, "originReceiptId"))
                    || request.quantity().compareTo(number(previous, "quantity")) != 0
                    || !request.returnDate().equals(previous.get("postedDate"))
                    || !clean(request.reason()).equals(previous.get("notes"))) {
                throw conflict("This purchase return has already been posted with different details");
            }
            return previous;
        }
        noFuture(scope, request.returnDate());
        var receipt = store.get(scope, RETURNABLE_RECEIPTS + " AND m.id=:id", "Supplier receipt", "id", request.receiptId());
        if (request.returnDate().isBefore((LocalDate) receipt.get("postedDate"))) {
            throw invalid("A purchase return cannot be dated before the receipt");
        }
        requireWithin(request.quantity(), number(receipt, "remaining"), "returnable receipt quantity and available stock");
        UUID balanceId = id(receipt, "balanceId");
        BigDecimal unitCost = number(receipt, "stockUnitCost");
        adjustStock(scope, balanceId, request.quantity().negate(), BigDecimal.ZERO);
        UUID movementId = store.insert(scope, """
            INSERT INTO fleet_stock_movements (tenant_id,branch_id,balance_id,movement_type,quantity,unit_cost,value_amount,
                posted_date,actor_id,supplier,purchase_order,batch_serial,request_id,origin_receipt_id,return_request_key,notes)
            VALUES (:tenant,:branch,:balance,'PURCHASE_RETURN',:quantity,:cost,:value,:date,:actor,:supplier,
                :order,:batch,:request,:receipt,:key,:notes) RETURNING id
            """, "balance", balanceId, "quantity", request.quantity(), "cost", unitCost, "value", value(request.quantity(), unitCost),
            "date", request.returnDate(), "supplier", receipt.get("supplier"), "order", receipt.get("purchaseOrder"),
            "batch", receipt.get("batchSerial"), "request", receipt.get("requestId"), "receipt", request.receiptId(),
            "key", request.requestKey(), "notes", clean(request.reason()));
        store.audit(scope, "fleet.stock.purchase_return", "fleet_stock_movement", movementId);
        return movement(scope, movementId);
    }

    @Transactional
    public Map<String, Object> createPurchase(WorkshopScope scope, PurchaseInput request) {
        store.lockBranch(scope);
        stockStore(scope, request.storeId());
        if (request.jobId() != null) {
            store.openJob(scope, request.jobId());
        }
        UUID partId = resolvePart(scope, request.partId(), request.sku(), request.description(), request.specification(), null);
        UUID purchaseId = store.insert(scope, """
            INSERT INTO fleet_parts_purchase_requests(tenant_id,branch_id,part_id,store_id,job_id,quantity,required_date,
                suggested_supplier,reason,requested_by)
            VALUES(:tenant,:branch,:part,:store,:job,:quantity,:required,:supplier,:reason,:actor) RETURNING id
            """, "part", partId, "store", request.storeId(), "job", request.jobId(), "quantity", request.quantity(),
            "required", request.requiredDate(), "supplier", clean(request.supplier()), "reason", clean(request.reason()));
        store.audit(scope, "fleet.purchase.requested", "fleet_parts_purchase_request", purchaseId);
        return purchase(scope, purchaseId);
    }

    @Transactional
    public Map<String, Object> actOnPurchase(WorkshopScope scope, UUID purchaseId, PurchaseAction request) {
        store.lockBranch(scope);
        var purchase = purchase(scope, purchaseId);
        String before = text(purchase, "status");
        String next;
        switch (request.action()) {
            case "APPROVE", "REJECT" -> {
                if (!"PENDING".equals(before)) throw conflict("Only pending requests can be approved or rejected");
                if (scope.userId().equals(id(purchase,"requestedBy"))
                        && settings.defaults(scope.tenantId(),scope.branchId()).independentApprover()) {
                    throw conflict("An independent reviewer must decide this purchase request");
                }
                next = "APPROVE".equals(request.action()) ? "APPROVED" : "REJECTED";
            }
            case "CANCEL" -> {
                if (!Set.of("PENDING", "APPROVED").contains(before)) throw conflict("Only pending or unreceived approved requests can be cancelled");
                if (clean(request.note()) == null) throw invalid("Enter the reason for cancelling the purchase request or order");
                next = "CANCELLED";
            }
            default -> throw invalid("Unknown purchase request action");
        }
        store.update(scope, """
            UPDATE fleet_parts_purchase_requests SET status=:status,decided_by=:actor,decided_at=now(),decision_note=:note
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "status", next, "note", clean(request.note()), "id", purchaseId);
        store.audit(scope, "fleet.purchase." + next.toLowerCase(Locale.ROOT), "fleet_parts_purchase_request", purchaseId);
        return purchase(scope, purchaseId);
    }

    @Transactional
    public Map<String, Object> issuePurchaseOrder(WorkshopScope scope, UUID purchaseId, PurchaseOrderInput input) {
        store.lockBranch(scope);
        var request = purchase(scope, purchaseId);
        if (!"APPROVED".equals(text(request, "status")) || request.get("purchaseOrderNo") != null) {
            throw conflict("A purchase order requires an approved, unreceived request without an existing purchase order");
        }
        store.update(scope, """
            UPDATE fleet_parts_purchase_requests
            SET purchase_order_no=tmsone_next_number(:tenant,'PURCHASE_ORDER'),ordered_supplier=:supplier,
                ordered_unit_price=:price,ordered_currency=:currency,ordered_on=:today,ordered_by=:actor
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "supplier", clean(input.supplier()), "price", input.unitPrice(), "currency", store.currency(scope),
            "today", store.today(scope), "id", purchaseId);
        store.audit(scope, "fleet.purchase.order_issued", "fleet_parts_purchase_request", purchaseId);
        return purchase(scope, purchaseId);
    }

    private UUID resolvePart(WorkshopScope scope, UUID partId, String sku, String description, String specification, BigDecimal level) {
        if (partId != null) {
            return id(part(scope, partId), "id");
        }
        if (clean(sku) == null) {
            throw invalid("Select a part or enter a new SKU and part description");
        }
        var known = store.list(scope, "SELECT id FROM fleet_spare_parts WHERE tenant_id=:tenant AND branch_id=:branch AND sku=:sku",
            "sku", code(sku));
        if (!known.isEmpty()) {
            return id(known.getFirst(), "id");
        }
        if (clean(description) == null) {
            throw invalid("Enter a description for the new SKU");
        }
        return insertPart(scope, sku, description, specification, "EA", level == null ? BigDecimal.ZERO : level);
    }

    private UUID insertPart(WorkshopScope scope, String sku, String description, String specification, String unit, BigDecimal level) {
        try {
            return store.insert(scope, """
                INSERT INTO fleet_spare_parts(tenant_id,branch_id,sku,description,specification,unit,reorder_level)
                VALUES(:tenant,:branch,:sku,:description,:specification,:unit,:level) RETURNING id
                """, "sku", code(sku), "description", clean(description), "specification", clean(specification),
                "unit", code(unit), "level", level);
        } catch (DuplicateKeyException error) {
            throw conflict("A part with this SKU already exists in the branch");
        }
    }

    private UUID postInbound(WorkshopScope scope, UUID partId, UUID storeId, String bin,
                             BigDecimal quantity, BigDecimal unitCost, boolean quarantine) {
        return store.insert(scope, """
            INSERT INTO fleet_stock_balances(tenant_id,branch_id,part_id,store_id,bin,on_hand,unit_cost,quarantined)
            VALUES(:tenant,:branch,:part,:store,:bin,:onHand,:unitCost,:quarantined)
            ON CONFLICT(tenant_id,branch_id,store_id,bin,part_id) DO UPDATE
            SET unit_cost=CASE WHEN excluded.on_hand=0 THEN fleet_stock_balances.unit_cost ELSE
                round((fleet_stock_balances.on_hand*fleet_stock_balances.unit_cost + excluded.on_hand*excluded.unit_cost)
                    / (fleet_stock_balances.on_hand + excluded.on_hand),4) END,
                on_hand=fleet_stock_balances.on_hand + excluded.on_hand,
                quarantined=fleet_stock_balances.quarantined + excluded.quarantined
            RETURNING id
            """, "part", partId, "store", storeId, "bin", code(bin),
            "onHand", quarantine ? BigDecimal.ZERO : quantity, "unitCost", quarantine ? BigDecimal.ZERO : unitCost,
            "quarantined", quarantine ? quantity : BigDecimal.ZERO);
    }

    private void adjustStock(WorkshopScope scope, UUID balanceId, BigDecimal onHand, BigDecimal reserved) {
        store.update(scope, """
            UPDATE fleet_stock_balances SET on_hand=on_hand+:onHand,reserved=reserved+:reserved
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "onHand", onHand, "reserved", reserved, "id", balanceId);
    }

    private void releaseReservation(WorkshopScope scope, Map<String, Object> reservation, String note) {
        BigDecimal remaining = number(reservation, "remaining");
        UUID reservationId = id(reservation, "id");
        UUID balanceId = id(reservation, "balanceId");
        adjustStock(scope, balanceId, BigDecimal.ZERO, remaining.negate());
        store.update(scope, """
            UPDATE fleet_part_reservations SET remaining=0,status='RELEASED'
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", reservationId);
        postMovement(scope, basic(balanceId, id(reservation, "jobId"), "RELEASE", remaining, number(balance(scope, balanceId), "unitCost"),
            BigDecimal.ZERO, store.today(scope), reservationId, note));
    }

    private UUID postMovement(WorkshopScope scope, Movement movement) {
        UUID movementId = store.insert(scope, """
            INSERT INTO fleet_stock_movements(tenant_id,branch_id,balance_id,job_id,movement_type,quantity,unit_cost,value_amount,
                posted_date,actor_id,supplier,purchase_order,batch_serial,mechanic,origin_issue_id,reservation_id,request_id,return_condition,notes)
            VALUES(:tenant,:branch,:balance,:job,:type,:quantity,:unitCost,:value,:date,:actor,:supplier,:purchaseOrder,
                :batch,:mechanic,:issue,:reservation,:request,:condition,:notes) RETURNING id
            """, "balance", movement.balanceId(), "job", movement.jobId(), "type", movement.type(),
            "quantity", movement.quantity(), "unitCost", movement.unitCost(), "value", movement.value(), "date", movement.date(),
            "supplier", movement.supplier(), "purchaseOrder", movement.purchaseOrder(), "batch", movement.batchSerial(),
            "mechanic", movement.mechanic(), "issue", movement.originIssueId(), "reservation", movement.reservationId(),
            "request", movement.requestId(), "condition", movement.condition(), "notes", movement.notes());
        store.audit(scope, "fleet.stock." + movement.type().toLowerCase(Locale.ROOT), "fleet_stock_movement", movementId);
        return movementId;
    }

    private void postCost(WorkshopScope scope, Map<String, Object> job, String source, UUID movementId, LocalDate date, BigDecimal amount) {
        if (amount.signum() != 0) {
            costs.record(scope.tenantId(), scope.branchId(), id(job, "vehicleId"), "PARTS", date, amount, source, movementId, text(job, "code"));
        }
    }

    private Map<String, Object> balance(WorkshopScope scope, UUID id) {
        return store.get(scope, STOCK_SELECT + " AND a.id=:id", "Stock bin", "id", id);
    }

    private Map<String, Object> reservation(WorkshopScope scope, UUID id) {
        return store.get(scope, RESERVATION_SELECT + " AND a.id=:id", "Stock reservation", "id", id);
    }

    Map<String, Object> purchase(WorkshopScope scope, UUID id) {
        return store.get(scope, PURCHASE_SELECT + " AND x.id=:id", "Purchase request", "id", id);
    }

    Map<String, Object> movement(WorkshopScope scope, UUID id) {
        return store.get(scope, MOVEMENT_SELECT + " AND m.id=:id", "Stock movement", "id", id);
    }

    private Map<String, Object> part(WorkshopScope scope, UUID id) {
        return store.get(scope, "SELECT * FROM fleet_spare_parts WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id", "Part", "id", id);
    }

    private Map<String, Object> stockStore(WorkshopScope scope, UUID id) {
        return store.get(scope, "SELECT id,code,name FROM fleet_stores WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id", "Store", "id", id);
    }

    private void noFuture(WorkshopScope scope, LocalDate date) {
        if (date.isAfter(store.today(scope))) throw invalid("A posted stock movement cannot be dated in the future");
    }

    private static void requireWithin(BigDecimal quantity, BigDecimal max, String reason) {
        if (quantity.compareTo(max) > 0) throw conflict("Quantity exceeds " + reason + " (" + max.stripTrailingZeros().toPlainString() + ")");
    }

    static BigDecimal value(BigDecimal quantity, BigDecimal cost) {
        BigDecimal amount = quantity.multiply(cost).setScale(2, RoundingMode.HALF_UP);
        if (amount.precision() > 16) throw invalid("The stock transaction amount is too large");
        return amount;
    }

    private static String code(String input) {
        return input.strip().toUpperCase(Locale.ROOT);
    }

    private static Movement basic(UUID balanceId, UUID jobId, String type, BigDecimal quantity, BigDecimal cost, BigDecimal value,
                                  LocalDate date, UUID reservationId, String notes) {
        return new Movement(balanceId, jobId, type, quantity, cost, value, date, null, null, null, null,
            null, reservationId, null, null, clean(notes));
    }

    private record Movement(UUID balanceId, UUID jobId, String type, BigDecimal quantity, BigDecimal unitCost, BigDecimal value,
                            LocalDate date, String supplier, String purchaseOrder, String batchSerial, String mechanic,
                            UUID originIssueId, UUID reservationId, UUID requestId, String condition, String notes) { }
}
