package com.tmsone.platform.analytics;

import static com.tmsone.platform.analytics.AnalyticsReportCatalog.report;

import com.tmsone.platform.analytics.AnalyticsReportCatalog.Report;
import java.util.List;
import java.util.stream.Stream;

final class TransezReportSources {
    private TransezReportSources() { }

    static List<Report> reports() {
        return Stream.of(masters(), projects(), fuel(), fleet()).flatMap(List::stream).toList();
    }

    private static List<Report> masters() {
        return List.of(
            report("CUSTOMER_MASTER", "Customer master", "دليل العملاء", "management", "settings.view", false, true, false,
                "code name address phone email status", """
                SELECT id AS c_id,code,name,billing_address AS address,phone,email,
                       CASE WHEN active THEN 'ACTIVE' ELSE 'INACTIVE' END AS status
                FROM transport_customers WHERE tenant_id=:tenant AND branch_id=:branch
                """),
            master("SUPPLIER", "Supplier master", "دليل الموردين", "code name country city address phone email status",
                "details->>'countryCode' AS country,details->>'city' AS city,details->>'address' AS address,details->>'contactPhone' AS phone,details->>'email' AS email"),
            master("FOREMAN", "Workshop foreman master", "دليل مشرفي الورشة", "code name phone email status",
                "details->>'contactPhone' AS phone,details->>'email' AS email"),
            master("SALESPERSON", "Salesperson master", "دليل مندوبي المبيعات", "code name phone email status",
                "details->>'contactPhone' AS phone,details->>'email' AS email"),
            master("VESSEL", "Vessel master", "دليل السفن", "code name reference country provider status",
                "details->>'imo' AS reference,details->>'flagCountry' AS country,details->>'operator' AS provider"),
            master("LOCATION", "Location master", "دليل المواقع", "code name kind address phone status",
                "details->>'type' AS kind,details->>'address' AS address,details->>'contactPhone' AS phone"),
            master("COMMODITY", "Material and commodity master", "دليل المواد والأصناف", "code name kind status",
                "details->>'unit' AS kind"),
            report("LANE_MASTER", "Route and lane master", "دليل الطرق والمسارات", "management", "settings.view", false, false, false,
                "code name pickup delivery km status", """
                SELECT m.code,m.name,a.name AS pickup,z.name AS delivery,
                       (m.details->>'distanceKm')::numeric AS km,CASE WHEN m.active THEN 'ACTIVE' ELSE 'INACTIVE' END AS status
                FROM master_data_records m
                LEFT JOIN master_data_records a ON (a.tenant_id,a.branch_id,a.id::text)=(m.tenant_id,m.branch_id,m.details->>'originId')
                LEFT JOIN master_data_records z ON (z.tenant_id,z.branch_id,z.id::text)=(m.tenant_id,m.branch_id,m.details->>'destinationId')
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.kind='LANE'
                """),
            report("DRIVER_MASTER", "Driver master and licence details", "دليل السائقين وبيانات الرخصة", "driver", "fleet.view", false, false, false,
                "code name licence registration_due kind phone email status", """
                SELECT code,name,license_number AS licence,expiry_date AS registration_due,licence_class AS kind,phone,email,availability AS status
                FROM transport_resources WHERE tenant_id=:tenant AND branch_id=:branch AND kind='DRIVER'
                """),
            assets("VEHICLE", "Vehicle master and registration", "دليل المركبات وتسجيلها"),
            assets("TRAILER", "Trailer master and registration", "دليل المقطورات وتسجيلها"));
    }

    private static Report master(String kind, String name, String ar, String columns, String fields) {
        return report(kind+"_MASTER", name, ar, "management", "settings.view", false, false, false, columns, """
            SELECT code,name,CASE WHEN active THEN 'ACTIVE' ELSE 'INACTIVE' END AS status,%s
            FROM master_data_records WHERE tenant_id=:tenant AND branch_id=:branch AND kind='%s'
            """.formatted(fields,kind));
    }

    private static Report assets(String kind,String name,String ar) {
        return report(kind+"_MASTER", name, ar, "fleet", "fleet.view", false, false, true,
            "code name make model country vin ownership equipment registration_due insurance_due current_km status", """
            SELECT id AS v_id,code,name,registration_profile->>'make' AS make,registration_profile->>'model' AS model,
                registration_profile->>'country' AS country,vin,ownership,equipment,expiry_date AS registration_due,
                insurance_expiry AS insurance_due,odometer_km AS current_km,fleet_availability_state AS status
            FROM transport_resources WHERE tenant_id=:tenant AND branch_id=:branch AND kind='%s'
            """.formatted(kind));
    }

    private static List<Report> projects() {
        return List.of(
            report("PROJECT_REGISTER","Transport project register","سجل مشاريع النقل","operations","transport.view",true,true,false,
                "period_on reference name customer kind quantity weight_t bill_of_lading voyage status", """
                SELECT p.booking_date AS period_on,p.reference,p.name,c.name AS customer,p.customer_id AS c_id,
                    p.project_type AS kind,p.quantity,p.weight_tonnes AS weight_t,p.details->>'blCode' AS bill_of_lading,
                    p.details->>'voyage' AS voyage,p.status
                FROM transport_projects p JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(p.tenant_id,p.branch_id,p.customer_id)
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch
                """),
            job("PROJECT_JOB_REGISTER","Project and customer job register","سجل وظائف المشاريع والعملاء",""),
            job("EXTERNAL_VEHICLE_JOBS","Jobs by external vehicles","وظائف المركبات الخارجية"," AND j.execution_mode='EXTERNAL'"),
            report("JOB_DRIVER_COMMISSION","Job commission and cost by driver","عمولات وتكاليف الأعمال حسب السائق","commercial","finance.view",true,true,true,
                "period_on job_ref project customer driver helper vehicle commission posted status", """
                SELECT j.start_at::date AS period_on,j.reference AS job_ref,p.reference AS project,c.name AS customer,
                    p.customer_id AS c_id,d.code AS driver,h.code AS helper,v.code AS vehicle,t.vehicle_id AS v_id,
                    (j.totals->>'commissionCost')::numeric AS commission,(j.totals->>'totalCost')::numeric AS posted,j.status
                FROM transport_project_jobs j JOIN transport_projects p ON (p.tenant_id,p.branch_id,p.id)=(j.tenant_id,j.branch_id,j.project_id)
                JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(p.tenant_id,p.branch_id,p.customer_id)
                LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(j.tenant_id,j.branch_id,j.trip_id)
                LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
                LEFT JOIN transport_resources h ON (h.tenant_id,h.branch_id,h.id)=(t.tenant_id,t.branch_id,t.helper_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                WHERE j.tenant_id=:tenant AND j.branch_id=:branch AND j.status<>'CANCELLED'
                """),
            report("PROFORMA_REGISTER","Proforma invoice register","سجل الفواتير المبدئية","commercial","finance.view",true,true,false,
                "period_on reference customer status currency net tax total invoice", """
                SELECT p.document_on AS period_on,p.reference,p.customer_name AS customer,p.customer_id AS c_id,
                    p.status,p.currency,p.net_amount AS net,p.tax_amount AS tax,p.total_amount AS total,i.reference AS invoice
                FROM commercial_proformas p
                LEFT JOIN commercial_invoices i ON (i.tenant_id,i.branch_id,i.id)=(p.tenant_id,p.branch_id,p.invoice_id)
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch
                """),
            report("PROJECT_JOB_BILLING","Project job and invoice extract","كشف الأعمال والفواتير حسب المشروع","commercial","finance.view",true,true,false,
                "period_on project job_ref customer delivery_order container invoice status net tax total currency", """
                SELECT i.invoice_on AS period_on,p.reference AS project,j.reference AS job_ref,i.customer_name AS customer,
                    i.customer_id AS c_id,j.delivery_order_reference AS delivery_order,m.container_number AS container,
                    i.reference AS invoice,i.status,i.currency,sum(l.net_amount) AS net,sum(l.tax_amount) AS tax,
                    sum(l.net_amount+l.tax_amount) AS total
                FROM commercial_invoices i JOIN commercial_invoice_lines l
                    ON (l.tenant_id,l.branch_id,l.invoice_id)=(i.tenant_id,i.branch_id,i.id)
                JOIN transport_project_jobs j ON (j.tenant_id,j.branch_id,j.order_id)=(l.tenant_id,l.branch_id,l.order_id) AND j.status='COMPLETED'
                JOIN transport_projects p ON (p.tenant_id,p.branch_id,p.id)=(j.tenant_id,j.branch_id,j.project_id)
                LEFT JOIN transport_project_containers m ON (m.tenant_id,m.branch_id,m.project_id,m.id)=(j.tenant_id,j.branch_id,j.project_id,j.container_id)
                WHERE i.tenant_id=:tenant AND i.branch_id=:branch
                GROUP BY i.id,p.reference,j.reference,j.delivery_order_reference,m.container_number
                """));
    }

    private static Report job(String id,String name,String ar,String filter) {
        return report(id,name,ar,"operations","transport.view",true,true,true,
            "period_on project job_ref customer delivery_order container seal trip vehicle kind status quantity", """
            SELECT j.start_at::date AS period_on,p.reference AS project,j.reference AS job_ref,c.name AS customer,
                p.customer_id AS c_id,j.delivery_order_reference AS delivery_order,m.container_number AS container,m.seal_number AS seal,
                t.reference AS trip,v.code AS vehicle,t.vehicle_id AS v_id,j.execution_mode AS kind,j.status,
                (j.totals->>'quantity')::numeric AS quantity
            FROM transport_project_jobs j JOIN transport_projects p ON (p.tenant_id,p.branch_id,p.id)=(j.tenant_id,j.branch_id,j.project_id)
            JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(p.tenant_id,p.branch_id,p.customer_id)
            LEFT JOIN transport_project_containers m ON (m.tenant_id,m.branch_id,m.project_id,m.id)=(j.tenant_id,j.branch_id,j.project_id,j.container_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(j.tenant_id,j.branch_id,j.trip_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            WHERE j.tenant_id=:tenant AND j.branch_id=:branch
            """+filter);
    }

    private static List<Report> fuel() {
        return List.of(
            report("FUEL_TANKS","Fuel tank register","سجل خزانات الوقود","energy","fleet_care.view",false,false,false,
                "tank name location fuel capacity_litres balance_litres price status", """
                SELECT code AS tank,name,location,fuel_type AS fuel,capacity_litres,stock_litres AS balance_litres,
                       average_unit_cost AS price,CASE WHEN active THEN 'ACTIVE' ELSE 'INACTIVE' END AS status
                FROM fleet_fuel_tanks WHERE tenant_id=:tenant AND branch_id=:branch
                """),
            report("FUEL_PUMPS","Fuel pump register","سجل مضخات الوقود","energy","fleet_care.view",false,false,false,
                "pump name tank fuel meter status", """
                SELECT p.code AS pump,p.name,t.code AS tank,t.fuel_type AS fuel,p.meter_litres AS meter,
                       CASE WHEN p.active THEN 'ACTIVE' ELSE 'INACTIVE' END AS status
                FROM fleet_fuel_pumps p JOIN fleet_fuel_tanks t ON (t.tenant_id,t.branch_id,t.id)=(p.tenant_id,p.branch_id,p.tank_id)
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch
                """),
            report("FUEL_TANK_ACTIVITY","Tank receipts, issues and reconciliation","استلام وصرف وتسوية وقود الخزانات","energy","fleet_care.view",true,false,true,
                "period_on reference tank pump fuel event litres before_litres balance_litres meter amount vehicle driver trip actor", """
                SELECT (e.occurred_at AT TIME ZONE :zone)::date AS period_on,e.reference,t.code AS tank,p.code AS pump,
                    t.fuel_type AS fuel,e.event_type AS event,e.quantity_delta AS litres,e.before_litres,
                    e.after_litres AS balance_litres,e.after_meter_litres AS meter,e.value_amount AS amount,v.code AS vehicle,
                    e.vehicle_id AS v_id,d.code AS driver,tr.reference AS trip,u.display_name AS actor
                FROM fleet_fuel_depot_events e JOIN fleet_fuel_tanks t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.tank_id)
                LEFT JOIN fleet_fuel_pumps p ON (p.tenant_id,p.branch_id,p.id)=(e.tenant_id,e.branch_id,e.pump_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
                LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(e.tenant_id,e.branch_id,e.driver_id)
                LEFT JOIN transport_trips tr ON (tr.tenant_id,tr.branch_id,tr.id)=(e.tenant_id,e.branch_id,e.trip_id)
                LEFT JOIN app_users u ON u.id=e.actor_id
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch
                """),
            diesel("DIESEL_ISSUES","Detailed diesel issues","تفاصيل صرف الديزل",""),
            diesel("DIESEL_EXTERNAL","External diesel issues","صرف الديزل الخارجي"," AND f.source<>'OWNED_DEPOT'"),
            report("DIESEL_ISSUE_SUMMARY","Daily diesel issues by source and tank","ملخص صرف الديزل اليومي حسب المصدر والخزان",
                "energy","fleet_care.view",true,false,false,"period_on tank source litres amount", """
                SELECT (f.filled_at AT TIME ZONE :zone)::date AS period_on,t.code AS tank,f.source,
                    sum(f.litres) AS litres,sum(f.total_amount) AS amount
                FROM fleet_fuel_fills f
                LEFT JOIN fleet_fuel_depot_events e ON (e.tenant_id,e.branch_id,e.fill_id)=(f.tenant_id,f.branch_id,f.id)
                LEFT JOIN fleet_fuel_tanks t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.tank_id)
                WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.fuel_type='DIESEL'
                GROUP BY period_on,t.code,f.source
                """),
            diesel("DIESEL_DRIVER","Diesel issues by driver","صرف الديزل حسب السائق"," AND f.driver_id IS NOT NULL"));
    }

    private static Report diesel(String id,String name,String ar,String filter) {
        return report(id,name,ar,"energy","fleet_care.view",true,false,true,
            "period_on reference tank pump source vehicle driver trip litres price amount current_km", """
            SELECT (f.filled_at AT TIME ZONE :zone)::date AS period_on,f.receipt_reference AS reference,
                t.code AS tank,p.code AS pump,f.source,v.code AS vehicle,f.vehicle_id AS v_id,d.code AS driver,tr.reference AS trip,
                f.litres,f.price_per_litre AS price,f.total_amount AS amount,f.odometer_km AS current_km
            FROM fleet_fuel_fills f JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(f.tenant_id,f.branch_id,f.driver_id)
            LEFT JOIN transport_trips tr ON (tr.tenant_id,tr.branch_id,tr.id)=(f.tenant_id,f.branch_id,f.trip_id)
            LEFT JOIN fleet_fuel_depot_events e ON (e.tenant_id,e.branch_id,e.fill_id)=(f.tenant_id,f.branch_id,f.id)
            LEFT JOIN fleet_fuel_tanks t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.tank_id)
            LEFT JOIN fleet_fuel_pumps p ON (p.tenant_id,p.branch_id,p.id)=(e.tenant_id,e.branch_id,e.pump_id)
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.fuel_type='DIESEL'
            """+filter);
    }

    private static List<Report> fleet() {
        return List.of(
            movement("VEHICLE_MOVEMENT","Vehicle trip movements","تحركات المركبات","vehicle_id"),
            movement("TRAILER_MOVEMENT","Trailer trip movements","تحركات المقطورات","trailer_id"),
            report("TYRE_ACTIVITY","Tyre activity across serials","سجل نشاط الإطارات","energy","fleet_care.view",true,false,true,
                "period_on tyre vehicle wheel event reason description actor", """
                SELECT e.event_on AS period_on,t.serial AS tyre,v.code AS vehicle,e.vehicle_id AS v_id,
                    e.position AS wheel,e.action AS event,e.reason,e.notes AS description,u.display_name AS actor
                FROM fleet_tyre_events e JOIN fleet_tyres t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.tyre_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
                LEFT JOIN app_users u ON u.id=e.actor_id
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch
                """),
            report("TYRE_REMOVALS","Tyre removal report","تقرير نزع الإطارات","energy","fleet_care.view",true,false,true,
                "period_on tyre vehicle wheel current_km km reason", """
                SELECT f.removed_on AS period_on,t.serial AS tyre,v.code AS vehicle,f.vehicle_id AS v_id,
                    f.position AS wheel,f.removed_odometer_km AS current_km,m.km,e.reason
                FROM fleet_tyre_fitments f JOIN fleet_tyre_fitment_mileage m ON (m.tenant_id,m.branch_id,m.id)=(f.tenant_id,f.branch_id,f.id)
                JOIN fleet_tyres t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.tyre_id)
                JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
                LEFT JOIN LATERAL (
                    SELECT reason FROM fleet_tyre_events e WHERE
                    (e.tenant_id,e.branch_id,e.tyre_id,e.vehicle_id,e.position,e.event_on)=
                    (f.tenant_id,f.branch_id,f.tyre_id,f.vehicle_id,f.position,f.removed_on)
                    AND e.action IN ('REMOVED','RETREAD_SENT','DISPOSED') ORDER BY e.created_at DESC,e.id LIMIT 1
                ) e ON true
                WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND f.removed_on IS NOT NULL
                """),
            report("PARTS_MASTER","Parts list and part types","قائمة قطع الغيار وأنواعها","care","fleet_care.view",false,false,false,
                "sku description part_type reorder", """
                SELECT p.sku,p.description,m.name AS part_type,p.reorder_level AS reorder
                FROM fleet_spare_parts p LEFT JOIN master_data_records m ON (m.tenant_id,m.branch_id,m.id)=(p.tenant_id,p.branch_id,p.part_type_id)
                WHERE p.tenant_id=:tenant AND p.branch_id=:branch
                """),
            report("PARTS_SUPPLIER","Parts by recorded supplier","قطع الغيار حسب المورد المسجل","care","fleet_care.view",false,false,false,
                "sku description supplier part_type", """
                SELECT DISTINCT p.sku,p.description,m.supplier,k.name AS part_type
                FROM fleet_stock_movements m JOIN fleet_stock_balances b ON (b.tenant_id,b.branch_id,b.id)=(m.tenant_id,m.branch_id,m.balance_id)
                JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(b.tenant_id,b.branch_id,b.part_id)
                LEFT JOIN master_data_records k ON (k.tenant_id,k.branch_id,k.id)=(p.tenant_id,p.branch_id,p.part_type_id)
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.movement_type='RECEIPT' AND m.supplier IS NOT NULL
                """),
            report("STORE_ISSUES","Store issues by date, part and workshop job","صرف المخزن حسب التاريخ والقطعة وعمل الورشة","care","fleet_care.view",true,false,true,
                "period_on store sku description job vehicle quantity amount", """
                SELECT m.posted_date AS period_on,s.code AS store,p.sku,p.description,w.code AS job,v.code AS vehicle,
                    w.vehicle_id AS v_id,m.quantity,m.value_amount AS amount
                FROM fleet_stock_movements m JOIN fleet_stock_balances b ON (b.tenant_id,b.branch_id,b.id)=(m.tenant_id,m.branch_id,m.balance_id)
                JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(b.tenant_id,b.branch_id,b.part_id)
                JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(b.tenant_id,b.branch_id,b.store_id)
                LEFT JOIN fleet_work_orders w ON (w.tenant_id,w.branch_id,w.id)=(m.tenant_id,m.branch_id,m.job_id)
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.movement_type='ISSUE'
                """),
            report("PARTS_PURCHASE_ORDERS","Parts purchase order summary","ملخص أوامر شراء القطع","care","fleet_care.view",true,false,false,
                "period_on reference supplier sku description quantity outstanding_qty price amount currency status", """
                SELECT r.ordered_on AS period_on,r.purchase_order_no AS reference,r.ordered_supplier AS supplier,
                    p.sku,p.description,r.quantity,r.quantity-r.received AS outstanding_qty,r.ordered_unit_price AS price,
                    r.quantity*r.ordered_unit_price AS amount,r.ordered_currency AS currency,r.status
                FROM fleet_parts_purchase_requests r JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(r.tenant_id,r.branch_id,r.part_id)
                WHERE r.tenant_id=:tenant AND r.branch_id=:branch AND r.purchase_order_no IS NOT NULL
                """),
            report("PARTS_PURCHASE_RETURNS","Supplier purchase returns","مرتجعات شراء قطع الغيار إلى الموردين",
                "care","fleet_care.view",true,false,false,"period_on reference supplier sku description store quantity amount reason", """
                SELECT m.posted_date AS period_on,r.receipt_number AS reference,m.supplier,p.sku,p.description,s.code AS store,
                    m.quantity,m.value_amount AS amount,m.notes AS reason
                FROM fleet_stock_movements m
                JOIN fleet_stock_movements r ON (r.tenant_id,r.branch_id,r.id)=(m.tenant_id,m.branch_id,m.origin_receipt_id)
                JOIN fleet_stock_balances b ON (b.tenant_id,b.branch_id,b.id)=(m.tenant_id,m.branch_id,m.balance_id)
                JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(b.tenant_id,b.branch_id,b.part_id)
                JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(b.tenant_id,b.branch_id,b.store_id)
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND m.movement_type='PURCHASE_RETURN'
                """),
            report("VEHICLE_ACCIDENTS","Vehicle incidents and accidents","حوادث المركبات","fleet","fleet.view",true,false,true,
                "period_on reference vehicle requirement severity status description", """
                SELECT (c.created_at AT TIME ZONE :zone)::date AS period_on,c.reference,v.code AS vehicle,c.resource_id AS v_id,
                    c.requirement,c.priority AS severity,c.status,c.notes AS description
                FROM fleet_compliance_records c JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(c.tenant_id,c.branch_id,c.resource_id)
                WHERE c.tenant_id=:tenant AND c.branch_id=:branch AND c.record_type='INCIDENT' AND v.kind IN ('VEHICLE','TRAILER')
                """),
            report("MONTHLY_VEHICLE_COST","Monthly vehicle cost summary","ملخص تكلفة المركبات الشهري","fleet","fleet.view",true,false,true,
                "month vehicle category amount", """
                SELECT max(e.incurred_on) AS period_on,to_char(e.incurred_on,'YYYY-MM') AS month,
                    v.code AS vehicle,e.vehicle_id AS v_id,e.category,sum(e.amount) AS amount
                FROM fleet_cost_entries e JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(e.tenant_id,e.branch_id,e.vehicle_id)
                WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.incurred_on BETWEEN :from AND :to
                GROUP BY to_char(e.incurred_on,'YYYY-MM'),v.code,e.vehicle_id,e.category
                """));
    }

    private static Report movement(String id,String name,String ar,String vehicleColumn) {
        return report(id,name,ar,"operations","transport.view",true,false,true,
            "period_on trip vehicle driver planned actual status", """
            SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,
                t.reference AS trip,v.code AS vehicle,v.id AS v_id,d.code AS driver,t.planned_dispatch_at AS planned,
                (SELECT min(e.occurred_at) FROM transport_events e
                 WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id) AND e.event_type='DISPATCHED') AS actual,t.status
            FROM transport_trips t JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.%s)
            LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status<>'CANCELLED'
            """.formatted(vehicleColumn));
    }
}
