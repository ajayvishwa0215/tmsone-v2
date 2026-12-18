package com.tmsone.platform.projects;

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
class ProjectProfitability {
    private static final String PROJECT_ORDERS = """
        WITH project_assignments AS (
            SELECT o.id AS order_id,o.reference AS order_reference,j.trip_id AS job_trip_id,o.trip_id AS order_trip_id
            FROM transport_project_jobs j
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(j.tenant_id,j.branch_id,j.order_id)
            WHERE j.tenant_id=:tenant AND j.branch_id=:branch AND j.project_id=:project AND j.status<>'CANCELLED'
        ), project_orders AS (
            SELECT DISTINCT order_id,order_reference FROM project_assignments
        ), project_invoice_lines AS (
            SELECT l.invoice_id,l.order_id,l.trip_id,l.net_amount,o.order_reference
            FROM project_orders o
            JOIN commercial_invoice_lines l ON (l.tenant_id,l.branch_id,l.order_id)=(:tenant,:branch,o.order_id)
        )
        """;

    private static final String PROJECT_TRIPS = PROJECT_ORDERS + """
        , project_trip_orders AS (
            SELECT j.order_id,a.trip_id
            FROM project_assignments j
            CROSS JOIN LATERAL (VALUES (j.job_trip_id),(j.order_trip_id)) a(trip_id)
            WHERE a.trip_id IS NOT NULL
            UNION
            SELECT l.order_id,l.trip_id FROM project_invoice_lines l
            UNION
            SELECT h.order_id,a.trip_id
            FROM project_orders o
            JOIN transport_order_handoffs h ON (h.tenant_id,h.branch_id,h.order_id)=(:tenant,:branch,o.order_id)
            CROSS JOIN LATERAL (VALUES (h.source_trip_id),(h.target_trip_id)) a(trip_id)
        ), project_trips AS (
            SELECT t.id,t.reference FROM (SELECT DISTINCT trip_id FROM project_trip_orders) a
            JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(:tenant,:branch,a.trip_id)
        )
        """;

    private static final String INVOICES = PROJECT_ORDERS + """
        SELECT i.id,i.reference,i.document_type,i.status,trim(i.currency) AS currency,i.invoice_on,i.total_amount,
            sum(l.net_amount) AS project_net_amount,
            array_agg(DISTINCT l.order_reference::text ORDER BY l.order_reference::text) AS order_references
        FROM project_invoice_lines l
        JOIN commercial_invoices i ON (i.tenant_id,i.branch_id,i.id)=(:tenant,:branch,l.invoice_id)
        GROUP BY i.id ORDER BY i.invoice_on DESC,i.reference
        """;

    private static final String SETTLEMENTS = PROJECT_TRIPS + """
        SELECT s.id,s.reference,s.status,trim(s.currency) AS currency,s.service_on,s.trip_id,t.reference AS trip_reference,
            s.payee_name,s.net_amount,s.payment_reference
        FROM project_trips t
        JOIN commercial_settlements s ON (s.tenant_id,s.branch_id,s.trip_id)=(:tenant,:branch,t.id)
        WHERE s.payee_type='DRIVER'
        ORDER BY s.service_on DESC,s.reference
        """;

    // Allocate the trip total equally across its orders, with the same cent rounding
    // as Trip / job profitability. Apply that split cumulatively across ledger rows
    // so each project receives exactly its share even when there are several sources.
    private static final String COSTS = PROJECT_TRIPS + """
        , trip_orders AS (
            SELECT a.trip_id,a.order_id
            FROM project_trips t
            JOIN transport_trip_orders a ON (a.tenant_id,a.branch_id,a.trip_id)=(:tenant,:branch,t.id)
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(a.tenant_id,a.branch_id,a.order_id)
            WHERE o.status NOT IN ('DRAFT','CANCELLED')
            UNION
            SELECT t.id,o.id
            FROM project_trips t
            JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.trip_id)=(:tenant,:branch,t.id)
            WHERE o.status NOT IN ('DRAFT','CANCELLED')
            UNION
            SELECT trip_id,order_id FROM project_trip_orders
        ), numbered AS (
            SELECT a.*,row_number() OVER (PARTITION BY trip_id ORDER BY order_id) AS position,
                count(*) OVER (PARTITION BY trip_id) AS order_count
            FROM trip_orders a
        ), project_positions AS (
            SELECT n.* FROM numbered n JOIN project_trip_orders p USING (trip_id,order_id)
        ), ledger AS (
            SELECT f.source_id,f.source_type,f.reference,f.trip_id,t.reference AS trip_reference,f.category,f.incurred_on,
                sum(f.amount) AS trip_amount
            FROM project_trips t
            JOIN commercial_cost_facts f ON (f.tenant_id,f.branch_id,f.trip_id)=(:tenant,:branch,t.id)
            WHERE f.kind='ACTUAL' AND f.bucket='TRIP'
            GROUP BY f.source_id,f.source_type,f.reference,f.trip_id,t.reference,f.category,f.incurred_on
        ), running AS (
            SELECT f.*,
                sum(trip_amount) OVER (PARTITION BY trip_id ORDER BY incurred_on,source_type,source_id,category,reference
                    ROWS UNBOUNDED PRECEDING) AS cumulative
            FROM ledger f
        )
        SELECT f.source_id,f.source_type,f.reference,f.trip_id,f.trip_reference,f.category,f.incurred_on,f.trip_amount,
            sum(
                round(f.cumulative*n.position/n.order_count,2)
                - round(f.cumulative*(n.position-1)/n.order_count,2)
                - round((f.cumulative-f.trip_amount)*n.position/n.order_count,2)
                + round((f.cumulative-f.trip_amount)*(n.position-1)/n.order_count,2)
            ) AS project_amount
        FROM running f JOIN project_positions n ON n.trip_id=f.trip_id
        GROUP BY f.source_id,f.source_type,f.reference,f.trip_id,f.trip_reference,f.category,f.incurred_on,f.trip_amount
        ORDER BY f.incurred_on DESC,f.trip_reference,f.category,f.source_type,f.source_id
        """;

    private final ProjectStore store;
    private final NamedParameterJdbcTemplate jdbc;

    ProjectProfitability(ProjectStore store, NamedParameterJdbcTemplate jdbc) {
        this.store = store;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(ProjectStore.Scope scope, UUID projectId) {
        var params = scope.params().addValue("project",projectId);
        var project = store.one("""
            SELECT p.reference,trim(t.currency) AS currency FROM transport_projects p
            JOIN tenants t ON t.id=p.tenant_id
            WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND p.id=:project
            """,params,"Project not found");
        String currency = (String)project.get("currency");

        List<Invoice> invoices = jdbc.query(INVOICES,params,(rs,n) -> new Invoice(
            rs.getObject("id",UUID.class),rs.getString("reference"),rs.getString("document_type"),rs.getString("status"),
            rs.getString("currency"),rs.getObject("invoice_on",LocalDate.class),rs.getBigDecimal("project_net_amount"),
            rs.getBigDecimal("total_amount"),List.of((String[])rs.getArray("order_references").getArray())));
        List<Settlement> settlements = jdbc.query(SETTLEMENTS,params,(rs,n) -> new Settlement(
            rs.getObject("id",UUID.class),rs.getString("reference"),rs.getString("status"),rs.getString("currency"),
            rs.getObject("service_on",LocalDate.class),rs.getObject("trip_id",UUID.class),rs.getString("trip_reference"),
            rs.getString("payee_name"),rs.getBigDecimal("net_amount"),rs.getString("payment_reference")));
        List<Cost> costs = jdbc.query(COSTS,params,(rs,n) -> new Cost(
            rs.getObject("source_id",UUID.class),rs.getString("source_type"),rs.getString("reference"),
            rs.getObject("trip_id",UUID.class),rs.getString("trip_reference"),rs.getString("category"),
            rs.getObject("incurred_on",LocalDate.class),rs.getBigDecimal("project_amount"),rs.getBigDecimal("trip_amount")));

        BigDecimal revenue = invoices.stream().filter(i -> "ISSUED".equals(i.status()) && currency.equals(i.currency()))
            .map(Invoice::projectNetAmount).reduce(BigDecimal.ZERO,BigDecimal::add);
        BigDecimal postedCost = costs.stream().map(Cost::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
        BigDecimal contribution = revenue.subtract(postedCost);
        BigDecimal marginPercent = revenue.signum() <= 0 ? null
            : contribution.movePointRight(2).divide(revenue,2,RoundingMode.HALF_UP);
        return new Report((String)project.get("reference"),currency,new Totals(revenue,postedCost,contribution,marginPercent),
            invoices,settlements,costs);
    }

    record Report(String projectReference, String currency, Totals totals, List<Invoice> invoices,
        List<Settlement> settlements, List<Cost> costs) { }
    record Totals(BigDecimal issuedRevenue, BigDecimal postedCost, BigDecimal contribution, BigDecimal marginPercent) { }
    record Invoice(UUID id, String reference, String documentType, String status, String currency, LocalDate invoiceDate,
        BigDecimal projectNetAmount, BigDecimal totalAmount, List<String> orderReferences) { }
    record Settlement(UUID id, String reference, String status, String currency, LocalDate serviceOn, UUID tripId,
        String tripReference, String payeeName, BigDecimal netAmount, String paymentReference) { }
    record Cost(UUID sourceId, String sourceType, String reference, UUID tripId, String tripReference, String category,
        LocalDate incurredOn, BigDecimal amount, BigDecimal tripAmount) { }
}
