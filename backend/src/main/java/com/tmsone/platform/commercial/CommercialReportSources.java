package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialProfitability.Dimension.ROUTE;
import static com.tmsone.platform.commercial.CommercialProfitability.Dimension.TRUCK;

public final class CommercialReportSources {
    private CommercialReportSources() { }

    public static String profitability(String dimension) {
        String filterColumn = switch (dimension) {
            case "CUSTOMER" -> ",nullif(group_key,'UNASSIGNED')::uuid AS c_id";
            case "TRUCK" -> ",nullif(group_key,'UNASSIGNED')::uuid AS v_id";
            default -> "";
        };
        return CommercialProfitability.source(CommercialProfitability.Dimension.valueOf(dimension)) + """
            SELECT max(service_on) AS period_on, min(group_label) AS reference,
                count(DISTINCT job_id) AS jobs, sum(expected) AS expected, sum(revenue) AS net,
                sum(estimated) AS estimated, sum(actual) AS posted, sum(actual)-sum(estimated) AS variance,
                sum(revenue)-sum(actual) AS profit,
                CASE WHEN sum(revenue)>0 THEN round(100*(sum(revenue)-sum(actual))/sum(revenue),2) END AS margin,
                CAST(:currency AS text) AS currency
            """ + filterColumn + "\nFROM report_entries GROUP BY group_key";
    }

    public static String operatingRatio() {
        return CommercialProfitability.source(TRUCK) + """
            SELECT max(service_on) AS period_on, to_char(service_on,'YYYY-MM') AS reference,
                sum(revenue) AS net, sum(actual) AS posted, sum(revenue)-sum(actual) AS profit,
                CASE WHEN sum(revenue)>0 THEN round(100*sum(actual)/sum(revenue),2) END AS operating_ratio,
                CAST(:currency AS text) AS currency
            FROM report_entries GROUP BY to_char(service_on,'YYYY-MM')
            """;
    }

    public static String marginScenario() {
        return CommercialProfitability.source(ROUTE) + """
            , projected AS (
                SELECT max(service_on) AS period_on,min(group_label) AS reference,
                    sum(revenue) AS net,sum(actual) AS posted,
                    CAST(:scenarioRevenuePct AS numeric) AS revenue_adjustment,CAST(:scenarioCostPct AS numeric) AS cost_adjustment,
                    round(sum(revenue)*(1+CAST(:scenarioRevenuePct AS numeric)/100),2) AS projected_revenue,
                    round(sum(actual)*(1+CAST(:scenarioCostPct AS numeric)/100),2) AS projected_cost
                FROM report_entries GROUP BY group_key
            )
            SELECT projected.*,projected_revenue-projected_cost AS projected_profit,
                CASE WHEN projected_revenue>0 THEN round(100*(projected_revenue-projected_cost)/projected_revenue,2) END AS projected_margin,
                CAST(:currency AS text) AS currency
            FROM projected
            """;
    }

    public static String leakage() {
        return """
            SELECT i.service_on AS period_on,i.reference,i.customer,i.issue AS status,t.reference AS trip,
                i.invoice_reference AS invoice,i.expected,i.actual AS recorded,i.difference AS amount
            FROM (
            """ + CommercialLeakage.ISSUES + """
            ) i LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(:tenant,:branch,i.trip_id)
            """;
    }
}
