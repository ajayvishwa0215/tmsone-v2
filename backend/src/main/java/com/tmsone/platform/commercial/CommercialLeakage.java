package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialPerformanceController.money;

import com.tmsone.platform.commercial.CommercialPerformanceController.Period;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class CommercialLeakage {

    static final String ISSUES = CommercialProfitability.TRIPS + """
        , delivered AS (
            SELECT o.id,o.reference,o.trip_id,o.rate,c.name AS customer,
                coalesce(p.delivered_at::date,t.service_on,o.delivery_at::date,o.pickup_at::date) AS service_on,
                coalesce(p.signature IN ('RECEIVER_SIGNED','DIGITAL_CONFIRMATION') OR p.file_name IS NOT NULL,false) AS proof_ready
            FROM transport_orders o
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN trips t ON t.id=o.trip_id
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('DELIVERED','CLOSED')
                AND coalesce(p.delivered_at::date,t.service_on,o.delivery_at::date,o.pickup_at::date) BETWEEN :from AND :to
        ), documents AS (
            SELECT l.order_id,i.id,i.reference,i.status,i.document_type,i.created_at,
                sum(l.expected_amount) AS expected,sum(l.net_amount) AS net
            FROM commercial_invoice_lines l JOIN commercial_invoices i
              ON (i.tenant_id,i.branch_id,i.id)=(l.tenant_id,l.branch_id,l.invoice_id)
            JOIN delivered d ON d.id=l.order_id
            WHERE l.tenant_id=:tenant AND l.branch_id=:branch AND i.currency=:currency AND i.status <> 'VOID'
            GROUP BY l.order_id,i.id,i.reference,i.status,i.document_type,i.created_at
        ), latest_invoice AS (
            SELECT DISTINCT ON (order_id) order_id,id,reference,status,expected
            FROM documents WHERE document_type='INVOICE'
            ORDER BY order_id,created_at DESC,id DESC
        ), billed AS (
            SELECT order_id,sum(net) AS net,count(*) FILTER (WHERE document_type='INVOICE') AS issued_invoices
            FROM documents WHERE status='ISSUED' GROUP BY order_id
        ), billing_flags AS (
            SELECT d.id AS order_id,d.trip_id,d.reference AS order_reference,d.customer,d.service_on,
                n.id AS invoice_id,n.reference AS invoice_reference,
                coalesce(n.expected,d.rate,0) AS expected,coalesce(b.net,0) AS actual,
                CASE
                    WHEN NOT d.proof_ready THEN 'MISSING_POD'
                    WHEN n.id IS NULL THEN 'DELIVERED_UNBILLED'
                    WHEN n.status IN ('DRAFT','APPROVED') THEN 'PENDING_INVOICE'
                    WHEN b.issued_invoices > 0 AND coalesce(b.net,0) < n.expected THEN 'UNDERBILLED'
                END AS issue
            FROM delivered d LEFT JOIN latest_invoice n ON n.order_id=d.id LEFT JOIN billed b ON b.order_id=d.id
        ), cost_flags AS (
            SELECT t.id AS trip_id,t.reference,t.service_on,
                coalesce(sum(f.amount) FILTER (WHERE f.kind='ESTIMATE'),0) AS estimated,
                coalesce(sum(f.amount) FILTER (WHERE f.kind='ACTUAL'),0) AS actual
            FROM trip_period t JOIN commercial_cost_facts f ON f.trip_id=t.id
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.bucket='TRIP' AND t.status IN ('DELIVERED','CLOSED')
            GROUP BY t.id,t.reference,t.service_on
        )
        SELECT issue,order_id,trip_id,order_reference AS reference,customer,service_on,invoice_id,invoice_reference,
            expected,actual,greatest(expected-actual,0) AS difference
        FROM billing_flags WHERE issue IS NOT NULL
        UNION ALL
        SELECT CASE WHEN estimated=0 THEN 'MISSING_ESTIMATE' ELSE 'COST_OVERRUN' END,NULL,trip_id,reference,NULL,
            service_on,NULL,NULL,estimated,actual,actual-estimated
        FROM cost_flags WHERE actual>estimated
        ORDER BY service_on DESC,issue,reference
        """;

    private final NamedParameterJdbcTemplate db;

    CommercialLeakage(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    Register register(Period period) {
        List<Issue> issues = db.query(ISSUES, period.parameters(), (rs, row) -> new Issue(
            rs.getString("issue"),rs.getObject("order_id", UUID.class),rs.getObject("trip_id", UUID.class),rs.getString("reference"),
            rs.getString("customer"),rs.getObject("service_on", LocalDate.class),rs.getObject("invoice_id", UUID.class),
            rs.getString("invoice_reference"),money(rs.getBigDecimal("expected")),money(rs.getBigDecimal("actual")),
            money(rs.getBigDecimal("difference"))));
        BigDecimal revenueAtRisk = issues.stream().filter(issue -> issue.orderId() != null)
            .map(Issue::difference).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal costOverrun = issues.stream().filter(issue -> "COST_OVERRUN".equals(issue.issue()))
            .map(Issue::difference).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Register(period.currency(),period.from(),period.to(),revenueAtRisk,costOverrun,issues);
    }

    record Issue(String issue,UUID orderId,UUID tripId,String reference,String customer,LocalDate serviceOn,
                 UUID invoiceId,String invoiceReference,BigDecimal expected,BigDecimal actual,BigDecimal difference) { }
    record Register(String currency,LocalDate from,LocalDate to,BigDecimal revenueAtRisk,BigDecimal costOverrun,List<Issue> issues) { }
}
