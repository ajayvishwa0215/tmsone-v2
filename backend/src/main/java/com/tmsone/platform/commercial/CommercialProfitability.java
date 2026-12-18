package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialPerformanceController.money;

import com.tmsone.platform.commercial.CommercialPerformanceController.Period;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CommercialProfitability {
    static final String TRIPS = """
        WITH trips AS (
            SELECT t.id,t.reference,t.vehicle_id,
                CASE WHEN EXISTS (SELECT 1 FROM transport_order_handoffs h
                    WHERE (h.tenant_id,h.branch_id,h.source_trip_id)=(t.tenant_id,t.branch_id,t.id)) THEN 0 ELSE t.rate END AS rate,
                t.status,
                COALESCE(p.delivered_on,t.planned_dispatch_at::date,(t.created_at AT TIME ZONE b.timezone)::date) AS service_on
            FROM transport_trips t
            JOIN branches b ON (b.tenant_id,b.id)=(t.tenant_id,t.branch_id)
            LEFT JOIN LATERAL (
                SELECT max(delivered_at)::date AS delivered_on FROM transport_pods p
                WHERE (p.tenant_id,p.branch_id,p.trip_id)=(t.tenant_id,t.branch_id,t.id)
            ) p ON true
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status <> 'CANCELLED'
        ), trip_period AS (
            SELECT * FROM trips WHERE service_on BETWEEN :from AND :to
        )
        """;

    private static final String JOBS = TRIPS + """
        , order_jobs AS (
            SELECT coalesce(t.id,o.id) AS job_id,t.id AS trip_id,coalesce(t.reference,o.reference) AS job_reference,
                t.vehicle_id,o.id AS order_id,o.reference AS order_reference,o.customer_id,c.name AS customer_name,
                o.pickup_location || ' → ' || o.delivery_location AS lane,
                COALESCE(t.service_on,o.delivery_at::date,o.pickup_at::date) AS service_on,o.rate AS saved_rate
            FROM transport_orders o
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN trips t ON t.id=o.trip_id
            WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED')
              AND COALESCE(t.service_on,o.delivery_at::date,o.pickup_at::date) BETWEEN :from AND :to
            UNION ALL
            SELECT t.id,t.id,t.reference,t.vehicle_id,NULL,NULL,NULL,NULL,NULL,t.service_on,coalesce(t.rate,0)
            FROM trip_period t
            WHERE NOT EXISTS (
                SELECT 1 FROM transport_orders o WHERE o.tenant_id=:tenant AND o.branch_id=:branch
                    AND o.trip_id=t.id AND o.status NOT IN ('DRAFT','CANCELLED')
            )
        ), issued AS (
            SELECT l.order_id,sum(l.net_amount) AS revenue
            FROM commercial_invoice_lines l JOIN commercial_invoices i
              ON (i.tenant_id,i.branch_id,i.id)=(l.tenant_id,l.branch_id,l.invoice_id)
            JOIN order_jobs j ON j.order_id=l.order_id
            WHERE l.tenant_id=:tenant AND l.branch_id=:branch AND i.currency=:currency AND i.status='ISSUED'
            GROUP BY l.order_id
        ), snapshots AS (
            SELECT l.order_id,i.id,i.created_at,
                (array_agg(l.contract_id ORDER BY l.contract_id) FILTER (WHERE l.contract_id IS NOT NULL))[1] AS contract_id,
                sum(l.expected_amount) AS expected
            FROM commercial_invoice_lines l JOIN commercial_invoices i
              ON (i.tenant_id,i.branch_id,i.id)=(l.tenant_id,l.branch_id,l.invoice_id)
            JOIN order_jobs j ON j.order_id=l.order_id
            WHERE l.tenant_id=:tenant AND l.branch_id=:branch AND i.currency=:currency
                AND i.status <> 'VOID' AND i.document_type='INVOICE'
            GROUP BY l.order_id,i.id,i.created_at
        ), current_snapshot AS (
            SELECT DISTINCT ON (order_id) order_id,id AS invoice_id,contract_id,expected
            FROM snapshots ORDER BY order_id,created_at DESC,id DESC
        ), trip_costs AS (
            SELECT f.trip_id,
                coalesce(sum(f.amount) FILTER (WHERE f.kind='ACTUAL'),0) AS actual_cost,
                coalesce(sum(f.amount) FILTER (WHERE f.kind='ESTIMATE'),0) AS estimated_cost
            FROM commercial_cost_facts f JOIN trip_period t ON t.id=f.trip_id
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.bucket='TRIP'
            GROUP BY f.trip_id
        ), jobs_numbered AS (
            SELECT j.*,s.contract_id,s.invoice_id,c.code AS contract_code,
                coalesce(s.expected,j.saved_rate,0) AS expected,coalesce(i.revenue,0) AS revenue,
                coalesce(a.estimated_cost,0) AS full_estimate,coalesce(a.actual_cost,0) AS full_actual,
                count(*) OVER (PARTITION BY j.job_id) AS order_count,
                row_number() OVER (PARTITION BY j.job_id ORDER BY j.order_id) AS order_number
            FROM order_jobs j
            LEFT JOIN issued i ON i.order_id=j.order_id
            LEFT JOIN current_snapshot s ON s.order_id=j.order_id
            LEFT JOIN commercial_contracts c ON (c.tenant_id,c.branch_id,c.id)=(:tenant,:branch,s.contract_id)
            LEFT JOIN trip_costs a ON a.trip_id=j.trip_id
        ), jobs AS (
            SELECT j.*,v.code AS truck_code,
                (round(j.full_estimate * j.order_number / j.order_count,2)
                    - round(j.full_estimate * (j.order_number-1) / j.order_count,2)) AS estimated,
                (round(j.full_actual * j.order_number / j.order_count,2)
                    - round(j.full_actual * (j.order_number-1) / j.order_count,2)) AS actual
            FROM jobs_numbered j
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(:tenant,:branch,j.vehicle_id)
        )
        """;

    private static final String TRUCK_ENTRIES = """
        , vehicle_facts AS (
            SELECT f.trip_id,coalesce(f.vehicle_id,t.vehicle_id) AS vehicle_id,
                coalesce(sum(f.amount) FILTER (WHERE f.kind='ESTIMATE'),0) AS estimated,
                coalesce(sum(f.amount) FILTER (WHERE f.kind='ACTUAL'),0) AS actual,
                CASE WHEN f.bucket='TRIP' AND t.id IS NOT NULL THEN t.service_on ELSE f.incurred_on END AS service_on
            FROM commercial_cost_facts f LEFT JOIN trips t ON t.id=f.trip_id
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch
                AND CASE WHEN f.bucket='TRIP' AND t.id IS NOT NULL THEN t.service_on ELSE f.incurred_on END BETWEEN :from AND :to
            GROUP BY f.trip_id,coalesce(f.vehicle_id,t.vehicle_id),CASE WHEN f.bucket='TRIP' AND t.id IS NOT NULL THEN t.service_on ELSE f.incurred_on END
        ), live_entries AS (
            SELECT coalesce(j.vehicle_id::text,'UNASSIGNED') AS group_key,
                coalesce(j.truck_code,'Unassigned vehicle') AS group_label,j.job_id,j.trip_id,j.job_reference,
                j.order_id,j.order_reference,j.invoice_id,j.customer_name,j.lane,j.contract_code,j.service_on,j.expected,j.revenue,
                0::numeric AS estimated,0::numeric AS actual
            FROM jobs j
            UNION ALL
            SELECT coalesce(f.vehicle_id::text,'UNASSIGNED'),coalesce(v.code,'Unassigned vehicle'),
                NULL,t.id,coalesce(t.reference,'Vehicle cost'),NULL,NULL,NULL,NULL,NULL,NULL,f.service_on,0,0,f.estimated,f.actual
            FROM vehicle_facts f LEFT JOIN trips t ON t.id=f.trip_id
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(:tenant,:branch,f.vehicle_id)
        )
        """;
    private static final String SUMS = """
        count(DISTINCT job_id) AS jobs, coalesce(sum(expected),0) AS expected,coalesce(sum(revenue),0) AS revenue,
        coalesce(sum(estimated),0) AS estimated,coalesce(sum(actual),0) AS actual
        """;

    private final NamedParameterJdbcTemplate db;
    private final CommercialProfitabilitySignoff signoff;

    CommercialProfitability(NamedParameterJdbcTemplate db, CommercialProfitabilitySignoff signoff) {
        this.db = db;
        this.signoff = signoff;
    }

    static String liveSource(Dimension dimension) {
        return JOBS + (dimension == Dimension.TRUCK ? TRUCK_ENTRIES : """
            , live_entries AS (
                SELECT %s AS group_key,%s AS group_label,job_id,trip_id,job_reference,order_id,order_reference,invoice_id,
                    customer_name,lane,contract_code,service_on,expected,revenue,estimated,actual FROM jobs
            )
            """.formatted(dimension.key, dimension.label));
    }

    static String source(Dimension dimension) {
        return liveSource(dimension) + """
            , report_entries AS (
                SELECT e.* FROM live_entries e WHERE NOT EXISTS (
                    SELECT 1 FROM commercial_profitability_days d
                    WHERE (d.tenant_id,d.branch_id,d.signed_on)=(:tenant,:branch,e.service_on)
                )
                UNION ALL
                SELECT e.group_key,e.group_label,e.job_id,e.trip_id,e.job_reference,e.order_id,e.order_reference,e.invoice_id,
                    e.customer_name,e.lane,e.contract_code,e.service_on,e.expected,e.revenue,e.estimated,e.actual
                FROM commercial_profitability_entries e
                JOIN commercial_profitability_periods p
                    ON (p.tenant_id,p.branch_id,p.id)=(e.tenant_id,e.branch_id,e.period_id) AND p.currency=:currency
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.dimension='%s' AND e.service_on BETWEEN :from AND :to
            )
            """.formatted(dimension.name());
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    Report report(Period period, Dimension dimension, String group) {
        if (group != null && group.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid profitability group");
        }
        var parameters = period.parameters();
        String source = source(dimension);
        List<Row> rows = db.query(source + " SELECT group_key,min(group_label) AS group_label," + SUMS + """
            FROM report_entries GROUP BY group_key ORDER BY group_label,group_key
            """, parameters, (rs, n) -> row(rs, rs.getString("group_key"), rs.getString("group_label")));
        Row total = db.queryForObject(source + " SELECT " + SUMS + " FROM report_entries", parameters,
            (rs, n) -> row(rs, "", ""));
        List<Detail> details = group == null ? List.of() : db.query(source + """
            SELECT trip_id,job_reference,order_id,order_reference,invoice_id,customer_name,lane,contract_code,service_on,
                expected,revenue,estimated,actual
            FROM report_entries WHERE group_key=:group
            ORDER BY service_on DESC,job_reference,order_reference NULLS LAST LIMIT 501
            """, parameters.addValue("group", group), (rs, n) -> new Detail(rs.getObject("trip_id", UUID.class),
                rs.getString("job_reference"),rs.getObject("order_id", UUID.class),rs.getString("order_reference"),rs.getObject("invoice_id", UUID.class),
                rs.getString("customer_name"),rs.getString("lane"),rs.getString("contract_code"),rs.getObject("service_on", LocalDate.class),
                money(rs.getBigDecimal("expected")),money(rs.getBigDecimal("revenue")),money(rs.getBigDecimal("estimated")),
                money(rs.getBigDecimal("actual"))));
        return new Report(period.currency(), period.from(), period.to(), dimension, total, rows,
            details.size() > 500 ? details.subList(0, 500) : details, details.size() > 500, signoff.overlapping(period));
    }

    private static Row row(ResultSet rs, String key, String label) throws SQLException {
        BigDecimal revenue = money(rs.getBigDecimal("revenue"));
        BigDecimal actual = money(rs.getBigDecimal("actual"));
        BigDecimal estimate = money(rs.getBigDecimal("estimated"));
        BigDecimal profit = revenue.subtract(actual);
        BigDecimal margin = revenue.signum() > 0 ? profit.movePointRight(2).divide(revenue, 2, RoundingMode.HALF_UP) : null;
        return new Row(key,label,rs.getLong("jobs"),money(rs.getBigDecimal("expected")),revenue,estimate,actual,actual.subtract(estimate),profit,margin);
    }

    enum Dimension {
        TRIP("job_id::text", "job_reference"),
        TRUCK("", ""),
        CUSTOMER("coalesce(customer_id::text,'UNASSIGNED')", "coalesce(customer_name,'Unassigned customer')"),
        ROUTE("coalesce(lower(lane),'UNASSIGNED')", "coalesce(lane,'Unassigned route')"),
        CONTRACT("coalesce(contract_id::text,'UNASSIGNED')", "coalesce(contract_code,'No contract captured')");

        final String key;
        final String label;

        Dimension(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    record Row(String key, String label, long jobs, BigDecimal expectedRevenue, BigDecimal revenue, BigDecimal estimatedCost,
               BigDecimal actualCost, BigDecimal costVariance, BigDecimal profit, BigDecimal marginPercent) { }
    record Detail(UUID tripId,String jobReference,UUID orderId,String orderReference,UUID invoiceId,String customer,String route,String contract,
                  LocalDate serviceOn,BigDecimal expectedRevenue,BigDecimal revenue,BigDecimal estimatedCost,BigDecimal actualCost) { }
    record Report(String currency, LocalDate from,LocalDate to,Dimension dimension,Row total,List<Row> rows,
                  List<Detail> details,boolean detailsTruncated,List<CommercialProfitabilitySignoff.SignedPeriod> signedPeriods) { }
}
