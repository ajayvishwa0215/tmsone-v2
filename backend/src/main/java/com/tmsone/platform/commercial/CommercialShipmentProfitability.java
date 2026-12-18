package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialPerformanceController.money;

import com.tmsone.platform.commercial.CommercialPerformanceController.Period;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class CommercialShipmentProfitability {
    private static final int PAGE_SIZE = 500;
    // Periods use the delivery POD's branch-local date, with the planned service date as a fallback.
    private static final String SHIPMENTS = """
        WITH selected AS MATERIALIZED (
            SELECT s.tenant_id,s.branch_id,s.order_id,s.mode,o.reference AS shipment_reference,c.name AS customer,
                service.service_on
            FROM transport_multimodal_shipments s
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(s.tenant_id,s.branch_id,s.order_id)
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            CROSS JOIN LATERAL (SELECT coalesce(p.delivered_at::date,t.planned_dispatch_at::date,
                o.delivery_at::date,o.pickup_at::date) AS service_on) service
            WHERE (s.tenant_id,s.branch_id)=(:tenant,:branch) AND o.status NOT IN ('DRAFT','CANCELLED')
                AND service.service_on BETWEEN :from AND :to
            ORDER BY service.service_on DESC,o.reference,s.order_id
            LIMIT :limit
        ), invoice_lines AS (
            SELECT l.order_id,i.id,i.reference,i.status,i.document_type,i.created_at,sum(l.net_amount) AS net
            FROM selected s
            JOIN commercial_invoice_lines l ON (l.tenant_id,l.branch_id,l.order_id)=(s.tenant_id,s.branch_id,s.order_id)
            JOIN commercial_invoices i ON (i.tenant_id,i.branch_id,i.id)=(l.tenant_id,l.branch_id,l.invoice_id)
            WHERE i.currency=:currency
                AND (i.status='ISSUED' OR (i.document_type='INVOICE' AND i.status IN ('DRAFT','APPROVED')))
            GROUP BY l.order_id,i.id,i.reference,i.status,i.document_type,i.created_at
        ), current_invoice AS (
            SELECT DISTINCT ON (order_id) order_id,id,reference,status,net
            FROM invoice_lines WHERE document_type='INVOICE'
            ORDER BY order_id,(status IN ('DRAFT','APPROVED')) DESC,created_at DESC,id DESC
        ), issued AS (
            SELECT order_id,sum(net) AS net FROM invoice_lines WHERE status='ISSUED' GROUP BY order_id
        )
        SELECT s.order_id,s.shipment_reference,s.customer,s.mode,s.service_on,
            i.id AS invoice_id,i.reference AS invoice_reference,i.status AS invoice_status,
            CASE WHEN i.status IN ('DRAFT','APPROVED') THEN i.net END AS projected_revenue,
            r.net AS issued_revenue
        FROM selected s
        LEFT JOIN current_invoice i ON i.order_id=s.order_id
        LEFT JOIN issued r ON r.order_id=s.order_id
        ORDER BY s.service_on DESC,s.shipment_reference,s.order_id
        """;

    private final NamedParameterJdbcTemplate db;
    private final MultimodalShipmentCosts costs;

    CommercialShipmentProfitability(NamedParameterJdbcTemplate db, MultimodalShipmentCosts costs) {
        this.db = db;
        this.costs = costs;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Report report(Period period) {
        var matches = db.query(SHIPMENTS, period.parameters().addValue("limit", PAGE_SIZE + 1), (rs, n) ->
            new Shipment(rs.getObject("order_id", UUID.class), rs.getString("shipment_reference"), rs.getString("customer"),
                rs.getString("mode"), rs.getObject("service_on", LocalDate.class), rs.getObject("invoice_id", UUID.class),
                rs.getString("invoice_reference"), rs.getString("invoice_status"), rs.getBigDecimal("projected_revenue"),
                rs.getBigDecimal("issued_revenue")));
        boolean hasMore = matches.size() > PAGE_SIZE;
        var page = hasMore ? matches.subList(0, PAGE_SIZE) : matches;
        var summaries = costs.forOrders(period.tenant(), period.branch(), period.currency(), page.stream().map(Shipment::orderId).toList());
        return new Report(period.currency(), period.from(), period.to(),
            page.stream().map(shipment -> row(shipment, summaries.get(shipment.orderId()))).toList(), hasMore);
    }

    private static Row row(Shipment shipment, MultimodalShipmentCosts.Summary summary) {
        BigDecimal projected = shipment.projectedRevenue();
        BigDecimal issued = shipment.issuedRevenue();
        BigDecimal completeCost = summary.actualLegCount() == summary.legs().size() ? summary.totalActualCost() : null;
        BigDecimal projectedProfit = profit(projected, completeCost);
        BigDecimal issuedProfit = profit(issued, completeCost);
        return new Row(shipment.orderId(), shipment.shipmentReference(), shipment.customer(), shipment.mode(), shipment.serviceOn(),
            shipment.invoiceId(), shipment.invoiceReference(), shipment.invoiceStatus(), projected, issued,
            summary.totalEstimatedCost(), summary.totalActualCost(), summary.estimatedLegCount(), summary.actualLegCount(),
            projectedProfit, margin(projectedProfit, projected), issuedProfit, margin(issuedProfit, issued), summary.legs());
    }

    private static BigDecimal profit(BigDecimal revenue, BigDecimal cost) {
        return revenue == null || cost == null ? null : money(revenue.subtract(cost));
    }

    private static BigDecimal margin(BigDecimal profit, BigDecimal revenue) {
        return profit == null || revenue.signum() <= 0 ? null : profit.movePointRight(2).divide(revenue, 2, RoundingMode.HALF_UP);
    }

    private record Shipment(UUID orderId, String shipmentReference, String customer, String mode, LocalDate serviceOn,
                            UUID invoiceId, String invoiceReference, String invoiceStatus, BigDecimal projectedRevenue, BigDecimal issuedRevenue) { }
    record Row(UUID orderId, String shipmentReference, String customer, String mode, LocalDate serviceOn,
               UUID invoiceId, String invoiceReference, String invoiceStatus, BigDecimal projectedRevenue, BigDecimal issuedRevenue,
               BigDecimal estimatedCost, BigDecimal actualCost, long estimatedLegCount, long actualLegCount,
               BigDecimal projectedProfit, BigDecimal projectedMarginPercent, BigDecimal issuedProfit,
               BigDecimal issuedMarginPercent, List<MultimodalShipmentCosts.Leg> legs) { }
    record Report(String currency, LocalDate from, LocalDate to, List<Row> rows, boolean hasMore) { }
}
