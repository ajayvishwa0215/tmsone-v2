package com.tmsone.platform.analytics;

import static com.tmsone.platform.analytics.AnalyticsReportCatalog.WHAT_IF_MARGIN;
import static com.tmsone.platform.analytics.AnalyticsReportCatalog.report;

import com.tmsone.platform.analytics.AnalyticsReportCatalog.Report;
import com.tmsone.platform.commercial.CommercialReportSources;
import java.util.List;
import java.util.stream.Stream;

final class AnalyticsReportAdditions {
    private AnalyticsReportAdditions() { }

    static List<Report> reports() {
        return Stream.of(operations(), fleet(), care(), energy(), commercial()).flatMap(List::stream).toList();
    }

    private static List<Report> operations() {
        return List.of(
            report("DISPATCH_ALLOCATION", "Dispatch plan and resource allocation", "خطة الإرسال وتخصيص الموارد",
                "operations", "transport.view", true, false, true,
                "period_on trip status planned vehicle trailer driver helper load_reference stops", """
                SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,
                    t.reference AS trip,t.status,t.planned_dispatch_at AS planned,v.code AS vehicle,
                    a.code AS trailer,d.name AS driver,h.name AS helper,l.reference AS load_reference,t.vehicle_id AS v_id,
                    (SELECT count(*) FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)) AS stops
                FROM transport_trips t
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                LEFT JOIN transport_resources a ON (a.tenant_id,a.branch_id,a.id)=(t.tenant_id,t.branch_id,t.trailer_id)
                LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
                LEFT JOIN transport_resources h ON (h.tenant_id,h.branch_id,h.id)=(t.tenant_id,t.branch_id,t.helper_id)
                LEFT JOIN transport_loads l ON (l.tenant_id,l.branch_id,l.id)=(t.tenant_id,t.branch_id,t.load_id)
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status NOT IN ('DRAFT','CANCELLED')
                """),
            report("MULTI_STOP", "Load consolidation and multi-stop trips", "تجميع الحمولات والرحلات متعددة المحطات",
                "operations", "transport.view", true, false, true,
                "period_on trip load_reference vehicle orders stops pickups drops weight_t status", """
                SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,
                    t.reference AS trip,l.reference AS load_reference,v.code AS vehicle,t.status,t.weight_tonnes AS weight_t,
                    t.vehicle_id AS v_id,s.stops,s.pickups,s.drops,o.orders
                FROM transport_trips t
                LEFT JOIN transport_loads l ON (l.tenant_id,l.branch_id,l.id)=(t.tenant_id,t.branch_id,t.load_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                CROSS JOIN LATERAL (
                    SELECT count(*) AS stops,count(*) FILTER (WHERE type='PICKUP') AS pickups,
                        count(*) FILTER (WHERE type='DELIVERY') AS drops
                    FROM transport_stops s WHERE (s.tenant_id,s.branch_id,s.trip_id)=(t.tenant_id,t.branch_id,t.id)
                ) s
                CROSS JOIN LATERAL (
                    SELECT count(*) AS orders FROM transport_trip_orders o
                    WHERE (o.tenant_id,o.branch_id,o.trip_id)=(t.tenant_id,t.branch_id,t.id)
                ) o
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status<>'CANCELLED'
                """),
            report("PICKUP_DELIVERY", "Pickup and delivery appointment performance", "أداء مواعيد الاستلام والتسليم",
                "service", "transport.view", true, false, true,
                "period_on trip vehicle kind location planned actual timing status", """
                SELECT s.appointment_at::date AS period_on,t.reference AS trip,v.code AS vehicle,s.type AS kind,
                    s.location,s.appointment_at AS planned,s.arrived_at AS actual,s.status,t.vehicle_id AS v_id,
                    CASE WHEN s.arrived_at>s.appointment_at THEN 'LATE'
                         WHEN s.arrived_at IS NOT NULL THEN 'ON_TIME' ELSE 'PENDING' END AS timing
                FROM transport_stops s
                JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.type IN ('PICKUP','DELIVERY')
                    AND s.appointment_at IS NOT NULL AND t.status<>'CANCELLED'
                """),
            report("SLA_SCORECARD", "Customer delivery SLA scorecard", "بطاقة التزام العملاء بمواعيد التسليم",
                "service", "transport.view", true, true, false,
                "period_on customer orders deliveries on_time late on_time_pct", """
                SELECT max(o.delivery_at)::date AS period_on,c.name AS customer,c.id AS c_id,count(*) AS orders,
                    count(p.id) AS deliveries,count(*) FILTER (WHERE p.delivered_at<=o.delivery_at) AS on_time,
                    count(*) FILTER (WHERE p.delivered_at>o.delivery_at) AS late,
                    round(100.0*count(*) FILTER (WHERE p.delivered_at<=o.delivery_at)/nullif(count(p.id),0),2) AS on_time_pct
                FROM transport_orders o
                JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
                LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
                WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED')
                    AND o.delivery_at::date BETWEEN :from AND :to
                GROUP BY c.id,c.name
                """),
            report("EXCEPTION_TREND", "Branch service and exception KPIs", "مؤشرات الخدمة والاستثناءات للفرع",
                "management", "transport.view", true, false, false,
                "period_on orders unassigned deliveries exceptions", """
                WITH activity AS (
                    SELECT o.pickup_at::date AS period_on,'ORDER' AS kind FROM transport_orders o
                    WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED')
                    UNION ALL
                    SELECT o.pickup_at::date,'UNASSIGNED' FROM transport_orders o
                    WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('BOOKED','PLANNED') AND o.trip_id IS NULL
                    UNION ALL
                    SELECT p.delivered_at::date,'PROOF' FROM transport_pods p WHERE p.tenant_id=:tenant AND p.branch_id=:branch
                    UNION ALL
                    SELECT e.occurred_at::date,'EXCEPTION' FROM transport_events e
                    WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.event_type IN ('DELAY','EXCEPTION')
                )
                SELECT period_on,count(*) FILTER (WHERE kind='ORDER') AS orders,count(*) FILTER (WHERE kind='UNASSIGNED') AS unassigned,
                    count(*) FILTER (WHERE kind='PROOF') AS deliveries,count(*) FILTER (WHERE kind='EXCEPTION') AS exceptions
                FROM activity GROUP BY period_on
                """),
            report("CAPACITY_TREND", "Demand, loaded capacity and utilization by day", "الطلب والسعة المحمّلة والاستغلال يومياً",
                "management", "transport.view", true, false, false,
                "period_on orders weight_t capacity_t utilization", """
                WITH demand AS (
                    SELECT pickup_at::date AS period_on,count(*) AS orders
                    FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch AND status NOT IN ('DRAFT','CANCELLED')
                    GROUP BY pickup_at::date
                ), capacity AS (
                    SELECT coalesce(t.planned_dispatch_at::date,(l.created_at AT TIME ZONE :zone)::date) AS period_on,
                        sum(l.total_weight_tonnes) AS weight_t,sum(l.capacity_tonnes) AS capacity_t,
                        round(100*sum(l.total_weight_tonnes) FILTER (WHERE l.capacity_tonnes IS NOT NULL)
                            / nullif(sum(l.capacity_tonnes),0),2) AS utilization
                    FROM transport_loads l LEFT JOIN transport_trips t
                        ON (t.tenant_id,t.branch_id,t.load_id)=(l.tenant_id,l.branch_id,l.id) AND t.status<>'CANCELLED'
                    WHERE l.tenant_id=:tenant AND l.branch_id=:branch AND l.status<>'CANCELLED'
                    GROUP BY 1
                )
                SELECT period_on,coalesce(d.orders,0) AS orders,c.weight_t,c.capacity_t,c.utilization
                FROM demand d FULL JOIN capacity c USING(period_on)
                """)
        );
    }

    private static List<Report> fleet() {
        return List.of(
            report("VEHICLE_ACTIVITY", "Vehicle utilization, trip output and observed km", "استغلال المركبات وإنتاجية الرحلات والمسافة المرصودة",
                "fleet", "fleet.view", true, false, true,
                "vehicle ownership trips completed active_days planned_km empty_km empty_pct km", """
                SELECT CAST(:to AS date) AS period_on,r.code AS vehicle,r.ownership,r.id AS v_id,
                    a.trips,a.completed,a.active_days,a.planned_km,a.empty_km,a.empty_pct,
                    CASE WHEN m.observations>1 AND m.last_km>=m.first_km THEN m.last_km-m.first_km END AS km
                FROM transport_resources r
                CROSS JOIN LATERAL (
                    SELECT count(*) AS trips,count(*) FILTER (WHERE t.status IN ('DELIVERED','CLOSED')) AS completed,
                        count(DISTINCT t.planned_dispatch_at::date) AS active_days,sum(p.distance_km) AS planned_km,
                        sum(p.empty_km) AS empty_km,round(100*sum(p.empty_km)/nullif(sum(p.distance_km)
                            FILTER(WHERE p.empty_km IS NOT NULL),0),2) AS empty_pct
                    FROM transport_trips t LEFT JOIN transport_routes p
                        ON (p.tenant_id,p.branch_id,p.trip_id)=(t.tenant_id,t.branch_id,t.id)
                    WHERE (t.tenant_id,t.branch_id)=(r.tenant_id,r.branch_id) AND r.id IN (t.vehicle_id,t.trailer_id)
                        AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
                        AND t.planned_dispatch_at::date BETWEEN :from AND :to
                ) a
                CROSS JOIN LATERAL (
                    SELECT count(*) AS observations,(array_agg(kilometres ORDER BY measured_at))[1] AS first_km,
                        (array_agg(kilometres ORDER BY measured_at DESC))[1] AS last_km
                    FROM fleet_odometer_readings m WHERE (m.tenant_id,m.branch_id,m.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
                        AND (m.measured_at AT TIME ZONE :zone)::date BETWEEN :from AND :to
                ) m
                WHERE r.tenant_id=:tenant AND r.branch_id=:branch AND r.kind IN ('VEHICLE','TRAILER')
                """),
            report("FLEET_COST", "Fleet operating cost by category", "تكلفة تشغيل الأسطول حسب الفئة",
                "fleet", "fleet_care.view", true, false, true,
                "period_on vehicle ownership category source reference trip posted currency", """
                SELECT e.incurred_on AS period_on,r.code AS vehicle,r.ownership,e.category,e.source_type AS source,
                    e.reference,t.reference AS trip,e.amount AS posted,CAST(:currency AS text) AS currency,e.vehicle_id AS v_id
                FROM fleet_cost_entries e
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
                LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.trip_id)
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch
                """),
            report("VEHICLE_LIFECYCLE", "Asset lifecycle and operating cost per km", "تكلفة دورة حياة المركبة والتشغيل لكل كم",
                "fleet", "fleet_care.view", true, false, true,
                "vehicle ownership acquisition posted total km cost_per_km currency", """
                WITH assets AS (
                    SELECT r.id,r.code,r.ownership,
                        CASE WHEN r.in_service_date BETWEEN :from AND :to THEN coalesce(r.acquisition_cost,0) ELSE 0 END AS acquisition,
                        coalesce(e.posted,0) AS posted,
                        CASE WHEN m.observations>1 AND m.last_km>=m.first_km THEN m.last_km-m.first_km END AS km
                    FROM transport_resources r
                    CROSS JOIN LATERAL (
                        SELECT sum(amount) AS posted FROM fleet_cost_entries e
                        WHERE (e.tenant_id,e.branch_id,e.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
                            AND e.incurred_on BETWEEN :from AND :to
                    ) e
                    CROSS JOIN LATERAL (
                        SELECT count(*) AS observations,(array_agg(kilometres ORDER BY measured_at))[1] AS first_km,
                            (array_agg(kilometres ORDER BY measured_at DESC))[1] AS last_km
                        FROM fleet_odometer_readings m WHERE (m.tenant_id,m.branch_id,m.vehicle_id)=(r.tenant_id,r.branch_id,r.id)
                            AND (m.measured_at AT TIME ZONE :zone)::date BETWEEN :from AND :to
                    ) m
                    WHERE r.tenant_id=:tenant AND r.branch_id=:branch AND r.kind IN ('VEHICLE','TRAILER')
                )
                SELECT CAST(:to AS date) AS period_on,id AS v_id,code AS vehicle,ownership,acquisition,posted,
                    acquisition+posted AS total,km,round(posted/nullif(km,0),2) AS cost_per_km,CAST(:currency AS text) AS currency
                FROM assets
                """),
            complianceDocuments("ASSET_EXPIRY", "Vehicle document and permit expiry", "انتهاء وثائق وتصاريح المركبات", "fleet", false),
            complianceDocuments("DRIVER_EXPIRY", "Driver licence and qualification expiry", "انتهاء رخص وتأهيلات السائقين", "driver", true),
            report("DRIVER_TRIP_HOURS", "Driver recorded availability and trip hours", "توفر السائق وساعات الرحلات المسجلة",
                "driver", "fleet.view", true, false, false,
                "period_on driver trip event actual status duration_hours", """
                SELECT h.local_time::date AS period_on,d.name AS driver,t.reference AS trip,h.reason AS event,
                    h.local_time AS actual,h.new_state AS status,NULL::numeric AS duration_hours
                FROM (
                    SELECT h.*,h.effective_from AT TIME ZONE :zone AS local_time FROM fleet_availability_history h
                    WHERE h.tenant_id=:tenant AND h.branch_id=:branch
                ) h
                JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(h.tenant_id,h.branch_id,h.resource_id) AND d.kind='DRIVER'
                LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(h.tenant_id,h.branch_id,h.related_trip_id)
                UNION ALL
                SELECT e.departed::date,d.name,t.reference,'TRIP_ELAPSED',e.departed,t.status,
                    round(extract(epoch FROM e.delivered-e.departed)/3600,2)
                FROM transport_trips t
                JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
                CROSS JOIN LATERAL (
                    SELECT min(occurred_at) FILTER (WHERE event_type='DEPARTED') AS departed,
                        min(occurred_at) FILTER (WHERE event_type='DELIVERED') AS delivered
                    FROM transport_events e WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
                ) e
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND e.delivered>=e.departed
                """),
            report("DRIVER_INCIDENTS", "Driver-reported safety incidents", "حوادث السلامة المبلّغ عنها من السائقين",
                "driver", "digital.view", true, false, true,
                "period_on driver trip vehicle kind severity location description status", """
                SELECT i.occurred_at::date AS period_on,d.name AS driver,t.reference AS trip,v.code AS vehicle,
                    t.vehicle_id AS v_id,i.incident_type AS kind,i.severity,i.location,i.details AS description,i.status
                FROM digital_driver_incidents i
                JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(i.tenant_id,i.branch_id,i.driver_id)
                JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(i.tenant_id,i.branch_id,i.trip_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                WHERE i.tenant_id=:tenant AND i.branch_id=:branch
                """)
        );
    }

    private static Report complianceDocuments(String id, String title, String titleAr, String group, boolean driver) {
        return report(id,title,titleAr,group,"fleet.view",true,false,!driver,
            "period_on reference resource requirement priority status blocked", """
            SELECT coalesce(c.valid_until,c.due_date) AS period_on,c.reference,r.code || ' · ' || r.name AS resource,
                c.requirement,c.priority,c.status,c.blocking::text AS blocked,r.id AS v_id
            FROM fleet_compliance_records c
            JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(c.tenant_id,c.branch_id,c.resource_id)
            WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.record_type='DOCUMENT'
                AND r.kind %s 'DRIVER'
            """.formatted(driver ? "=" : "<>"));
    }

    private static List<Report> care() {
        return List.of(
            report("SERVICE_HISTORY", "Completed service and workshop history", "سجل الخدمات وأعمال الورشة المكتملة",
                "care", "fleet_care.view", true, false, true,
                "period_on job vehicle category workshop mechanic description actual", """
                SELECT w.finished_at::date AS period_on,w.code AS job,r.code AS vehicle,w.category,w.workshop,w.mechanic,
                    w.description,w.finished_at AS actual,w.vehicle_id AS v_id
                FROM fleet_work_orders w
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.status='COMPLETED'
                """),
            report("MAINTENANCE_COST", "Maintenance expenditure by vehicle", "مصروف الصيانة حسب المركبة",
                "care", "fleet_care.view", true, false, true,
                "period_on vehicle reference category source posted currency", """
                SELECT e.incurred_on AS period_on,r.code AS vehicle,e.reference,e.category,e.source_type AS source,
                    e.amount AS posted,CAST(:currency AS text) AS currency,e.vehicle_id AS v_id
                FROM fleet_cost_entries e
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.category IN ('PARTS','LABOUR','MAINTENANCE')
                """),
            report("WORKSHOP_LABOUR", "Workshop elapsed time and labour spend", "الوقت المنقضي وتكلفة العمل في الورشة",
                "care", "fleet_care.view", true, false, true,
                "period_on job vehicle mechanic workshop category duration_hours posted", """
                SELECT w.finished_at::date AS period_on,w.code AS job,r.code AS vehicle,w.mechanic,w.workshop,w.category,
                    CASE WHEN w.finished_at>=w.started_at THEN round(extract(epoch FROM w.finished_at-w.started_at)/3600,2) END AS duration_hours,
                    w.actual_labour AS posted,w.vehicle_id AS v_id
                FROM fleet_work_orders w
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.status='COMPLETED'
                """),
            report("REPEAT_REPAIRS", "Repeated repair categories by vehicle", "فئات الإصلاح المتكررة حسب المركبة",
                "care", "fleet_care.view", true, false, true,
                "period_on vehicle category completed", """
                SELECT max(w.finished_at)::date AS period_on,r.code AS vehicle,w.category,count(*) AS completed,w.vehicle_id AS v_id
                FROM fleet_work_orders w
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.status='COMPLETED'
                    AND w.category NOT IN ('PREVENTIVE','INSPECTION') AND w.finished_at::date BETWEEN :from AND :to
                GROUP BY w.vehicle_id,r.code,w.category HAVING count(*)>1
                """),
            report("WORKSHOP_DOWNTIME", "Vehicle downtime recorded on job cards", "توقف المركبات المسجل في بطاقات العمل",
                "care", "fleet_care.view", true, false, true,
                "period_on vehicle job category workshop status duration_hours", """
                WITH downtime AS (
                    SELECT w.*,greatest(w.offroad_at,CAST(:from AS date)) AS window_start,
                        least(coalesce(w.finished_at,now() AT TIME ZONE :zone),CAST(:to AS date)+1) AS window_end
                    FROM fleet_work_orders w
                    WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.status<>'CANCELLED' AND w.offroad_at IS NOT NULL
                )
                SELECT w.window_start::date AS period_on,r.code AS vehicle,w.code AS job,w.category,w.workshop,w.status,
                    round(extract(epoch FROM (w.window_end-w.window_start))/3600,2) AS duration_hours,w.vehicle_id AS v_id
                FROM downtime w
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE w.window_end>w.window_start
                """),
            report("PART_MOVEMENTS", "Parts receipt, issue, return and reservation ledger", "سجل استلام وصرف وإرجاع وحجز القطع",
                "care", "fleet_care.view", true, false, true,
                "period_on reference kind sku description store bin quantity unit_rate amount supplier purchase_reference job vehicle", """
                SELECT m.posted_date AS period_on,m.id::text AS reference,m.movement_type AS kind,p.sku,p.description,s.code AS store,
                    b.bin,m.quantity,m.unit_cost AS unit_rate,m.value_amount AS amount,m.supplier,m.purchase_order AS purchase_reference,
                    w.code AS job,r.code AS vehicle,w.vehicle_id AS v_id
                FROM fleet_stock_movements m
                JOIN fleet_stock_balances b ON (b.tenant_id,b.branch_id,b.id)=(m.tenant_id,m.branch_id,m.balance_id)
                JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(b.tenant_id,b.branch_id,b.part_id)
                JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(b.tenant_id,b.branch_id,b.store_id)
                LEFT JOIN fleet_work_orders w ON (w.tenant_id,w.branch_id,w.id)=(m.tenant_id,m.branch_id,m.job_id)
                LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch
                """),
            report("PARTS_PURCHASE_REQUESTS", "Parts purchase and replenishment requests", "طلبات شراء وتجديد مخزون القطع",
                "care", "fleet_care.view", true, false, false,
                "period_on reference sku description store supplier quantity outstanding_qty due status", """
                SELECT (q.requested_at AT TIME ZONE :zone)::date AS period_on,q.code AS reference,p.sku,p.description,
                    s.code AS store,q.suggested_supplier AS supplier,q.quantity,q.required_date AS due,q.status,
                    CASE WHEN q.status IN ('REJECTED','CANCELLED') THEN 0 ELSE q.quantity-q.received END AS outstanding_qty
                FROM fleet_parts_purchase_requests q
                JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(q.tenant_id,q.branch_id,q.part_id)
                JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(q.tenant_id,q.branch_id,q.store_id)
                WHERE q.tenant_id=:tenant AND q.branch_id=:branch
                """)
        );
    }

    private static final String FUEL_ANALYSIS = """
        SELECT (f.filled_at AT TIME ZONE :zone)::date AS period_on,f.receipt_reference AS reference,
            v.code AS vehicle,t.reference AS trip,f.fuel_type AS fuel,f.fill_level AS kind,
            CASE WHEN f.comparable THEN f.interval_litres ELSE f.litres END AS litres,
            CASE WHEN f.comparable THEN f.interval_km END AS km,f.efficiency,
            f.review_state AS status,f.source,f.vehicle_id AS v_id
        FROM fleet_fuel_efficiency_history f
        JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
        LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.trip_id)
        WHERE f.tenant_id=:tenant AND f.branch_id=:branch
        """;

    private static List<Report> energy() {
        return List.of(
            report("FUEL_EFFICIENCY", "Full-to-full fuel consumption and km/L", "استهلاك الوقود والكفاءة بين التعبئات الكاملة",
                "energy", "fleet_care.view", true, false, true,
                "period_on reference vehicle trip fuel litres km efficiency source", FUEL_ANALYSIS + " AND f.efficiency IS NOT NULL"),
            report("FUEL_ANOMALIES", "Fuel variance and investigation register", "سجل فروقات الوقود والتحقيقات",
                "energy", "fleet_care.view", true, false, true,
                "period_on reference vehicle trip fuel litres km efficiency status source",
                FUEL_ANALYSIS + " AND (f.review_state='INVESTIGATE' OR f.efficiency_variance)"),
            report("FUEL_COST", "Recorded fuel cost by trip and vehicle", "تكلفة الوقود المسجلة حسب الرحلة والمركبة",
                "energy", "fleet_care.view", true, false, true,
                "period_on vehicle trip fuel litres posted currency", """
                SELECT (f.filled_at AT TIME ZONE :zone)::date AS period_on,r.code AS vehicle,t.reference AS trip,
                    f.fuel_type AS fuel,f.litres,f.total_amount AS posted,CAST(:currency AS text) AS currency,f.vehicle_id AS v_id
                FROM fleet_fuel_fills f
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
                LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.trip_id)
                WHERE f.tenant_id=:tenant AND f.branch_id=:branch
                """),
            report("TYRE_WEAR_COST", "Tyre life, wear and cost per km", "عمر الإطار والتآكل والتكلفة لكل كم",
                "energy", "fleet_care.view", false, false, false,
                "tyre model tread wear km posted cost_per_km status", """
                SELECT t.serial AS tyre,t.brand_model AS model,t.last_tread_mm AS tread,t.status,m.km,
                    greatest(coalesce(r.replacement_tread,t.initial_tread_mm)-t.last_tread_mm,0) AS wear,
                    t.purchase_cost+coalesce(r.cost,0) AS posted,
                    round((t.purchase_cost+coalesce(r.cost,0))/nullif(m.km,0),4) AS cost_per_km
                FROM fleet_tyres t
                CROSS JOIN LATERAL (
                    SELECT coalesce(sum(f.km),0) AS km
                    FROM fleet_tyre_fitment_mileage f WHERE (f.tenant_id,f.branch_id,f.tyre_id)=(t.tenant_id,t.branch_id,t.id)
                ) m
                CROSS JOIN LATERAL (
                    SELECT sum(actual_cost) AS cost,(array_agg(returned_tread_mm ORDER BY returned_on DESC,id))[1] AS replacement_tread
                    FROM fleet_tyre_retreads r WHERE (r.tenant_id,r.branch_id,r.tyre_id)=(t.tenant_id,t.branch_id,t.id) AND r.returned_on IS NOT NULL
                ) r
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch
                """),
            report("TYRE_DUE", "Current tyre inspection and removal watchlist", "قائمة الإطارات الحالية للفحص أو الإزالة",
                "energy", "fleet_care.view", false, false, true,
                "tyre model vehicle wheel tread condition due status", """
                SELECT t.serial AS tyre,t.brand_model AS model,r.code AS vehicle,f.position AS wheel,
                    t.last_tread_mm AS tread,t.last_condition AS condition,i.next_inspection_on AS due,t.status,f.vehicle_id AS v_id
                FROM fleet_tyres t
                JOIN fleet_tyre_fitments f ON (f.tenant_id,f.branch_id,f.tyre_id)=(t.tenant_id,t.branch_id,t.id) AND f.removed_on IS NULL
                JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
                LEFT JOIN LATERAL (
                    SELECT i.next_inspection_on FROM fleet_tyre_inspections i
                    WHERE (i.tenant_id,i.branch_id,i.tyre_id)=(t.tenant_id,t.branch_id,t.id)
                    ORDER BY i.inspected_on DESC,i.created_at DESC,i.id LIMIT 1
                ) i ON true
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch
                """)
        );
    }

    private static List<Report> commercial() {
        return List.of(
            profit("TRIP", "Trip and transport job P&L", "ربحية الرحلات وأعمال النقل", "commercial"),
            profit("TRUCK", "Truck-wise P&L", "الربحية حسب الشاحنة", "fleet"),
            profit("CUSTOMER", "Customer revenue and margin", "إيرادات العملاء وهوامش الربح", "commercial"),
            profit("ROUTE", "Lane and route profitability", "الربحية حسب خط السير", "commercial"),
            profit("CONTRACT", "Contract profitability", "ربحية العقود", "commercial"),
            report(WHAT_IF_MARGIN, "What-if rate and margin by lane", "تحليل سيناريو السعر وهامش الربح حسب خط السير",
                "management", "finance.view", true, false, false,
                "reference net posted revenue_adjustment cost_adjustment projected_revenue projected_cost projected_profit projected_margin currency",
                CommercialReportSources.marginScenario()),
            report("OPERATING_RATIO", "Monthly operating ratio", "نسبة التشغيل الشهرية",
                "commercial", "finance.view", true, false, false,
                "reference net posted profit operating_ratio currency", CommercialReportSources.operatingRatio()),
            report("REVENUE_LEAKAGE", "Unbilled jobs and revenue leakage", "أعمال غير مفوترة وتسرب الإيرادات",
                "commercial", "finance.view", true, false, false,
                "period_on reference trip customer invoice status expected recorded amount", CommercialReportSources.leakage()),
            report("RATE_AUDIT", "Rate contract and accessorial audit", "تدقيق عقود الأسعار والرسوم الإضافية",
                "commercial", "finance.view", false, true, false,
                "reference customer pickup delivery basis unit_rate surcharge currency period_on effective_until description status", """
                SELECT v.effective_from AS period_on,c.code || ' v' || v.version_no AS reference,u.name AS customer,
                    v.origin AS pickup,v.destination AS delivery,v.basis,v.unit_rate,v.fuel_surcharge_pct AS surcharge,
                    v.currency,v.effective_to AS effective_until,a.description,v.status,c.customer_id AS c_id
                FROM commercial_rate_versions v
                JOIN commercial_contracts c ON (c.tenant_id,c.branch_id,c.id)=(v.tenant_id,v.branch_id,v.contract_id)
                JOIN transport_customers u ON (u.tenant_id,u.branch_id,u.id)=(c.tenant_id,c.branch_id,c.customer_id)
                CROSS JOIN LATERAL (
                    SELECT string_agg(x.code || ' ' || x.amount,', ' ORDER BY x.code) AS description
                    FROM commercial_rate_accessorials x WHERE (x.tenant_id,x.branch_id,x.rate_version_id)=(v.tenant_id,v.branch_id,v.id)
                ) a
                WHERE v.tenant_id=:tenant AND v.branch_id=:branch
                """),
            report("ISSUED_INVOICE_DUE", "Issued invoice due dates and credit adjustments", "استحقاق الفواتير الصادرة وتسويات الإشعارات الدائنة",
                "commercial", "finance.view", true, true, false,
                "period_on reference customer due total recorded amount currency status", """
                SELECT i.invoice_on AS period_on,i.reference,i.customer_name AS customer,i.due_on AS due,
                    i.total_amount AS total,-coalesce(c.total_amount,0) AS recorded,i.total_amount+coalesce(c.total_amount,0) AS amount,
                    i.currency,i.customer_id AS c_id,
                    CASE WHEN i.total_amount+coalesce(c.total_amount,0)<=0 THEN 'CREDITED'
                         WHEN i.due_on<(now() AT TIME ZONE :zone)::date THEN 'PAST_DUE_DATE' ELSE 'CURRENT_DUE_DATE' END AS status
                FROM commercial_invoices i LEFT JOIN commercial_invoices c
                    ON (c.tenant_id,c.branch_id,c.credit_of)=(i.tenant_id,i.branch_id,i.id) AND c.status='ISSUED'
                WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.status='ISSUED' AND i.document_type='INVOICE'
                    AND i.currency=:currency
                """),
            report("DRIVER_SETTLEMENTS", "Driver settlement amounts, allowances and deductions", "مبالغ تسويات السائقين والبدلات والخصومات",
                "driver", "finance.view", true, false, true,
                "period_on reference trip driver basis allowances deductions net currency status", """
                SELECT s.service_on AS period_on,s.reference,t.reference AS trip,s.payee_name AS driver,s.pay_basis AS basis,
                    s.allowances,s.deductions,s.net_amount AS net,s.currency,s.status,s.vehicle_id AS v_id
                FROM commercial_settlements s
                JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
                WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND s.payee_type='DRIVER' AND s.currency=:currency
                """)
        );
    }

    private static Report profit(String dimension, String title, String titleAr, String group) {
        return report("PROFIT_" + dimension,title,titleAr,group,"finance.view",true,dimension.equals("CUSTOMER"),dimension.equals("TRUCK"),
            "reference jobs expected net estimated posted variance profit margin currency", CommercialReportSources.profitability(dimension));
    }
}
