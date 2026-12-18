package com.tmsone.platform.analytics;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

final class AnalyticsReportCatalog {
    static final String WHAT_IF_MARGIN = "WHAT_IF_MARGIN";

    private AnalyticsReportCatalog() { }

    private static final Map<String, Column> COLUMNS = Map.ofEntries(
        Map.entry("period_on", new Column("period_on", "Date", "التاريخ", "DATE")),
        Map.entry("month", new Column("month", "Month", "الشهر", "TEXT")),
        Map.entry("reference", new Column("reference", "Reference", "المرجع", "TEXT")),
        Map.entry("status", new Column("status", "Status", "الحالة", "TEXT")),
        Map.entry("customer", new Column("customer", "Customer", "العميل", "TEXT")),
        Map.entry("pickup", new Column("pickup", "Pickup", "الاستلام", "TEXT")),
        Map.entry("delivery", new Column("delivery", "Delivery", "التسليم", "TEXT")),
        Map.entry("cargo", new Column("cargo", "Cargo", "البضاعة", "TEXT")),
        Map.entry("weight_t", new Column("weight_t", "Weight t", "الوزن طن", "NUMBER")),
        Map.entry("equipment", new Column("equipment", "Equipment", "المعدات", "TEXT")),
        Map.entry("trip", new Column("trip", "Trip", "الرحلة", "TEXT")),
        Map.entry("vehicle", new Column("vehicle", "Vehicle", "المركبة", "TEXT")),
        Map.entry("driver", new Column("driver", "Driver", "السائق", "TEXT")),
        Map.entry("service", new Column("service", "Service", "الخدمة", "TEXT")),
        Map.entry("priority", new Column("priority", "Priority", "الأولوية", "TEXT")),
        Map.entry("planned", new Column("planned", "Planned time", "الوقت المخطط", "TIME")),
        Map.entry("actual", new Column("actual", "Actual time", "الوقت الفعلي", "TIME")),
        Map.entry("eta", new Column("eta", "Latest ETA", "الوصول المتوقع", "TIME")),
        Map.entry("created", new Column("created", "Created", "تاريخ الإنشاء", "TIME")),
        Map.entry("condition", new Column("condition", "Condition", "الحالة", "TEXT")),
        Map.entry("proof", new Column("proof", "Proof", "الإثبات", "TEXT")),
        Map.entry("attachment", new Column("attachment", "Attachment", "المرفق", "TEXT")),
        Map.entry("duration_hours", new Column("duration_hours", "Elapsed hours", "الساعات المنقضية", "NUMBER")),
        Map.entry("timing", new Column("timing", "Service timing", "توقيت الخدمة", "TEXT")),
        Map.entry("event", new Column("event", "Event", "الحدث", "TEXT")),
        Map.entry("location", new Column("location", "Location", "الموقع", "TEXT")),
        Map.entry("capacity_t", new Column("capacity_t", "Capacity t", "السعة طن", "NUMBER")),
        Map.entry("utilization", new Column("utilization", "Weight utilization %", "استغلال الوزن %", "NUMBER")),
        Map.entry("orders", new Column("orders", "Order count", "عدد الطلبات", "NUMBER")),
        Map.entry("trips", new Column("trips", "Trip count", "عدد الرحلات", "NUMBER")),
        Map.entry("completed", new Column("completed", "Completed count", "عدد المكتمل", "NUMBER")),
        Map.entry("km", new Column("km", "Distance km", "المسافة كم", "NUMBER")),
        Map.entry("empty_km", new Column("empty_km", "Planned empty km", "الكيلومترات الفارغة المخططة", "NUMBER")),
        Map.entry("amount", new Column("amount", "Amount", "المبلغ", "MONEY")),
        Map.entry("estimated", new Column("estimated", "Estimated", "تقديري", "MONEY")),
        Map.entry("posted", new Column("posted", "Actual cost", "التكلفة الفعلية", "MONEY")),
        Map.entry("variance", new Column("variance", "Actual less estimate", "فرق الفعلي عن التقديري", "MONEY")),
        Map.entry("currency", new Column("currency", "Currency", "العملة", "TEXT")),
        Map.entry("net", new Column("net", "Net amount", "صافي المبلغ", "MONEY")),
        Map.entry("tax", new Column("tax", "Tax", "الضريبة", "MONEY")),
        Map.entry("total", new Column("total", "Total amount", "الإجمالي", "MONEY")),
        Map.entry("kind", new Column("kind", "Type", "النوع", "TEXT")),
        Map.entry("category", new Column("category", "Category", "الفئة", "TEXT")),
        Map.entry("resource", new Column("resource", "Resource", "المورد", "TEXT")),
        Map.entry("reason", new Column("reason", "Reason", "السبب", "TEXT")),
        Map.entry("requirement", new Column("requirement", "Requirement", "المتطلب", "TEXT")),
        Map.entry("blocked", new Column("blocked", "Dispatch block", "منع الإرسال", "TEXT")),
        Map.entry("due", new Column("due", "Due date", "تاريخ الاستحقاق", "DATE")),
        Map.entry("due_km", new Column("due_km", "Due odometer km", "الاستحقاق عند كم", "NUMBER")),
        Map.entry("current_km", new Column("current_km", "Odometer km", "عداد المسافة كم", "NUMBER")),
        Map.entry("job", new Column("job", "Job card", "بطاقة العمل", "TEXT")),
        Map.entry("workshop", new Column("workshop", "Workshop", "الورشة", "TEXT")),
        Map.entry("description", new Column("description", "Description", "الوصف", "TEXT")),
        Map.entry("severity", new Column("severity", "Severity", "الخطورة", "TEXT")),
        Map.entry("recovery", new Column("recovery", "Recovery required", "الإنقاذ مطلوب", "TEXT")),
        Map.entry("sku", new Column("sku", "SKU", "رمز الصنف", "TEXT")),
        Map.entry("store", new Column("store", "Store", "المخزن", "TEXT")),
        Map.entry("bin", new Column("bin", "Bin", "الخانة", "TEXT")),
        Map.entry("on_hand", new Column("on_hand", "On hand", "المتوفر", "NUMBER")),
        Map.entry("reserved", new Column("reserved", "Reserved", "المحجوز", "NUMBER")),
        Map.entry("available", new Column("available", "Available", "المتاح", "NUMBER")),
        Map.entry("reorder", new Column("reorder", "Reorder level", "حد إعادة الطلب", "NUMBER")),
        Map.entry("fuel", new Column("fuel", "Fuel type", "نوع الوقود", "TEXT")),
        Map.entry("litres", new Column("litres", "Litres", "اللترات", "NUMBER")),
        Map.entry("price", new Column("price", "Price per litre", "السعر لكل لتر", "MONEY")),
        Map.entry("source", new Column("source", "Source", "المصدر", "TEXT")),
        Map.entry("imported", new Column("imported", "Posted rows", "الصفوف المسجلة", "NUMBER")),
        Map.entry("duplicates", new Column("duplicates", "Duplicate rows", "الصفوف المكررة", "NUMBER")),
        Map.entry("tyre", new Column("tyre", "Tyre serial", "الرقم التسلسلي للإطار", "TEXT")),
        Map.entry("model", new Column("model", "Model", "الطراز", "TEXT")),
        Map.entry("make", new Column("make", "Make", "الشركة المصنّعة", "TEXT")),
        Map.entry("wheel", new Column("wheel", "Position", "الموضع", "TEXT")),
        Map.entry("tread", new Column("tread", "Tread mm", "عمق النقشة مم", "NUMBER")),
        Map.entry("payee", new Column("payee", "Payee", "المستفيد", "TEXT")),
        Map.entry("basis", new Column("basis", "Rate basis", "أساس التسعير", "TEXT")),
        Map.entry("unit_rate", new Column("unit_rate", "Unit rate", "سعر الوحدة", "MONEY")),
        Map.entry("surcharge", new Column("surcharge", "Fuel surcharge %", "رسوم الوقود %", "NUMBER")),
        Map.entry("effective_until", new Column("effective_until", "Effective until", "ساري حتى", "DATE")),
        Map.entry("updated", new Column("updated", "Updated", "تاريخ التحديث", "TIME")),
        Map.entry("requests", new Column("requests", "Request count", "عدد الطلبات", "NUMBER")),
        Map.entry("deliveries", new Column("deliveries", "Proof count", "عدد إثباتات التسليم", "NUMBER")),
        Map.entry("trailer", new Column("trailer", "Trailer", "المقطورة", "TEXT")),
        Map.entry("helper", new Column("helper", "Helper", "المساعد", "TEXT")),
        Map.entry("load_reference", new Column("load_reference", "Load", "الحمولة", "TEXT")),
        Map.entry("stops", new Column("stops", "Stop count", "عدد المحطات", "NUMBER")),
        Map.entry("pickups", new Column("pickups", "Pickup count", "عدد الاستلام", "NUMBER")),
        Map.entry("drops", new Column("drops", "Delivery stop count", "عدد محطات التسليم", "NUMBER")),
        Map.entry("active_days", new Column("active_days", "Days with a dispatched trip", "أيام مع رحلات مرسلة", "NUMBER")),
        Map.entry("planned_km", new Column("planned_km", "Planned km", "الكيلومترات المخططة", "NUMBER")),
        Map.entry("empty_pct", new Column("empty_pct", "Planned empty running %", "المسير الفارغ المخطط %", "NUMBER")),
        Map.entry("ownership", new Column("ownership", "Ownership", "الملكية", "TEXT")),
        Map.entry("supplier", new Column("supplier", "Supplier", "المورد", "TEXT")),
        Map.entry("mechanic", new Column("mechanic", "Mechanic", "الفني", "TEXT")),
        Map.entry("quantity", new Column("quantity", "Quantity", "الكمية", "NUMBER")),
        Map.entry("outstanding_qty", new Column("outstanding_qty", "Outstanding quantity", "الكمية المتبقية", "NUMBER")),
        Map.entry("purchase_reference", new Column("purchase_reference", "Purchase order reference", "مرجع أمر الشراء", "TEXT")),
        Map.entry("efficiency", new Column("efficiency", "Fuel efficiency km/L", "كفاءة الوقود كم/لتر", "NUMBER")),
        Map.entry("cost_per_km", new Column("cost_per_km", "Cost per km", "التكلفة لكل كم", "MONEY")),
        Map.entry("acquisition", new Column("acquisition", "Registered acquisition cost", "تكلفة الشراء المسجلة", "MONEY")),
        Map.entry("wear", new Column("wear", "Tread wear mm", "تآكل النقشة مم", "NUMBER")),
        Map.entry("jobs", new Column("jobs", "Job count", "عدد أعمال النقل", "NUMBER")),
        Map.entry("expected", new Column("expected", "Expected amount", "المبلغ المتوقع", "MONEY")),
        Map.entry("recorded", new Column("recorded", "Recorded amount", "المبلغ المسجل", "MONEY")),
        Map.entry("profit", new Column("profit", "Job profit", "ربح العمل", "MONEY")),
        Map.entry("margin", new Column("margin", "Margin %", "هامش الربح %", "NUMBER")),
        Map.entry("operating_ratio", new Column("operating_ratio", "Operating ratio %", "نسبة التشغيل %", "NUMBER")),
        Map.entry("revenue_adjustment", new Column("revenue_adjustment", "Revenue change %", "تغيّر الإيرادات %", "NUMBER")),
        Map.entry("cost_adjustment", new Column("cost_adjustment", "Cost change %", "تغيّر التكلفة %", "NUMBER")),
        Map.entry("projected_revenue", new Column("projected_revenue", "Projected revenue", "الإيرادات المتوقعة", "MONEY")),
        Map.entry("projected_cost", new Column("projected_cost", "Projected cost", "التكلفة المتوقعة", "MONEY")),
        Map.entry("projected_profit", new Column("projected_profit", "Projected profit", "الربح المتوقع", "MONEY")),
        Map.entry("projected_margin", new Column("projected_margin", "Projected margin %", "هامش الربح المتوقع %", "NUMBER")),
        Map.entry("invoice", new Column("invoice", "Invoice", "الفاتورة", "TEXT")),
        Map.entry("allowances", new Column("allowances", "Allowances", "البدلات", "MONEY")),
        Map.entry("deductions", new Column("deductions", "Deductions", "الخصومات", "MONEY")),
        Map.entry("on_time", new Column("on_time", "On-time count", "عدد الملتزم بالمواعيد", "NUMBER")),
        Map.entry("late", new Column("late", "Late count", "عدد المتأخر", "NUMBER")),
        Map.entry("on_time_pct", new Column("on_time_pct", "On-time %", "الالتزام بالمواعيد %", "NUMBER")),
        Map.entry("exceptions", new Column("exceptions", "Exception count", "عدد الاستثناءات", "NUMBER")),
        Map.entry("unassigned", new Column("unassigned", "Unassigned count", "عدد غير المعيّن", "NUMBER")),
        Map.entry("code", new Column("code", "Code", "الرمز", "TEXT")),
        Map.entry("name", new Column("name", "Name", "الاسم", "TEXT")),
        Map.entry("active", new Column("active", "Active", "نشط", "TEXT")),
        Map.entry("project", new Column("project", "Project", "المشروع", "TEXT")),
        Map.entry("job_ref", new Column("job_ref", "Transport job", "عمل النقل", "TEXT")),
        Map.entry("delivery_order", new Column("delivery_order", "Delivery order", "أمر التسليم", "TEXT")),
        Map.entry("container", new Column("container", "Container", "الحاوية", "TEXT")),
        Map.entry("seal", new Column("seal", "Seal", "الختم", "TEXT")),
        Map.entry("voyage", new Column("voyage", "Voyage", "الرحلة البحرية", "TEXT")),
        Map.entry("bill_of_lading", new Column("bill_of_lading", "Bill of lading", "بوليصة الشحن", "TEXT")),
        Map.entry("tank", new Column("tank", "Tank", "الخزان", "TEXT")),
        Map.entry("pump", new Column("pump", "Pump", "المضخة", "TEXT")),
        Map.entry("capacity_litres", new Column("capacity_litres", "Capacity L", "السعة لتر", "NUMBER")),
        Map.entry("balance_litres", new Column("balance_litres", "Stock L", "الرصيد لتر", "NUMBER")),
        Map.entry("before_litres", new Column("before_litres", "Previous stock L", "الرصيد السابق لتر", "NUMBER")),
        Map.entry("meter", new Column("meter", "Meter L", "قراءة العداد لتر", "NUMBER")),
        Map.entry("commission", new Column("commission", "Commission", "العمولة", "MONEY")),
        Map.entry("vin", new Column("vin", "VIN / chassis", "رقم الهيكل", "TEXT")),
        Map.entry("licence", new Column("licence", "Licence number", "رقم الرخصة", "TEXT")),
        Map.entry("registration_due", new Column("registration_due", "Registration expiry", "انتهاء التسجيل", "DATE")),
        Map.entry("insurance_due", new Column("insurance_due", "Insurance expiry", "انتهاء التأمين", "DATE")),
        Map.entry("provider", new Column("provider", "Provider / operator", "المزود أو المشغل", "TEXT")),
        Map.entry("address", new Column("address", "Address", "العنوان", "TEXT")),
        Map.entry("country", new Column("country", "Country", "البلد", "TEXT")),
        Map.entry("city", new Column("city", "City", "المدينة", "TEXT")),
        Map.entry("phone", new Column("phone", "Phone", "الهاتف", "TEXT")),
        Map.entry("email", new Column("email", "Email", "البريد الإلكتروني", "TEXT")),
        Map.entry("part_type", new Column("part_type", "Part type", "نوع القطعة", "TEXT")),
        Map.entry("actor", new Column("actor", "Recorded by", "سجله", "TEXT"))
    );

    private static final List<Report> CORE_REPORTS = List.of(
        report("BRANCH_ACTIVITY", "Branch activity by day", "نشاط الفرع يومياً", "management", "transport.view", true, false, false,
            "period_on orders trips deliveries", """
            WITH events AS (
                SELECT (created_at AT TIME ZONE :zone)::date AS period_on,'ORDER' AS event
                FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch
                UNION ALL SELECT coalesce(planned_dispatch_at::date,(created_at AT TIME ZONE :zone)::date),'TRIP'
                FROM transport_trips WHERE tenant_id=:tenant AND branch_id=:branch AND status<>'CANCELLED'
                UNION ALL SELECT delivered_at::date,'POD' FROM transport_pods WHERE tenant_id=:tenant AND branch_id=:branch
            )
            SELECT period_on,count(*) FILTER(WHERE event='ORDER') AS orders,count(*) FILTER(WHERE event='TRIP') AS trips,
                count(*) FILTER(WHERE event='POD') AS deliveries FROM events GROUP BY period_on
            """),
        report("ORDERS", "Transport order register", "سجل أوامر النقل", "operations", "transport.view", true, true, false,
            "period_on reference customer pickup delivery cargo weight_t service status", """
            SELECT o.pickup_at::date AS period_on,o.reference,c.name AS customer,o.pickup_location AS pickup,
                o.delivery_location AS delivery,o.cargo_description AS cargo,o.weight_tonnes AS weight_t,o.service_type AS service,
                o.status,o.priority,o.customer_id AS c_id FROM transport_orders o JOIN transport_customers c
                ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
                WHERE o.tenant_id=:tenant AND o.branch_id=:branch
            """),
        report("ORDER_BACKLOG", "Open order backlog", "الأوامر المتراكمة", "operations", "transport.view", true, true, false,
            "period_on reference customer pickup delivery priority status", """
            SELECT o.pickup_at::date AS period_on,o.reference,c.name AS customer,o.pickup_location AS pickup,
                o.delivery_location AS delivery,o.cargo_description AS cargo,o.weight_tonnes AS weight_t,o.service_type AS service,
                o.status,o.priority,o.customer_id AS c_id FROM transport_orders o JOIN transport_customers c
                ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
                WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status IN ('DRAFT','BOOKED','PLANNED')
            """),
        report("TRIPS", "Trip and dispatch register", "سجل الرحلات والإرسال", "operations", "transport.view", true, false, true,
            "period_on reference vehicle driver status planned eta orders", """
            SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,
                t.reference,v.code AS vehicle,d.name AS driver,t.status,t.planned_dispatch_at AS planned,t.latest_eta AS eta,
                (SELECT count(*) FROM transport_trip_orders x WHERE (x.tenant_id,x.branch_id,x.trip_id)=(t.tenant_id,t.branch_id,t.id)) AS orders,
                t.vehicle_id AS v_id FROM transport_trips t
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch
            """),
        report("STOP_EVENTS", "Trip and stop event ledger", "سجل أحداث الرحلات والمحطات", "operations", "transport.view", true, false, true,
            "period_on trip vehicle actual event location eta", """
            SELECT e.occurred_at::date AS period_on,t.reference AS trip,v.code AS vehicle,e.occurred_at AS actual,
                e.event_type AS event,s.location,e.eta,t.vehicle_id AS v_id
            FROM transport_events e JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.trip_id)
            LEFT JOIN transport_stops s ON (s.tenant_id,s.branch_id,s.trip_id,s.id)=(e.tenant_id,e.branch_id,e.trip_id,e.stop_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch
            """),
        report("DELAY_EVENTS", "Trip delay register", "سجل تأخيرات الرحلات", "operations", "transport.view", true, false, true,
            "period_on trip vehicle actual event eta", """
            SELECT e.occurred_at::date AS period_on,t.reference AS trip,v.code AS vehicle,e.occurred_at AS actual,
                e.event_type AS event,s.location,e.eta,t.vehicle_id AS v_id
            FROM transport_events e JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(e.tenant_id,e.branch_id,e.trip_id)
            LEFT JOIN transport_stops s ON (s.tenant_id,s.branch_id,s.trip_id,s.id)=(e.tenant_id,e.branch_id,e.trip_id,e.stop_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            WHERE e.tenant_id=:tenant AND e.branch_id=:branch AND e.event_type='DELAY'
            """),
        report("LOAD_USAGE", "Load utilization and consolidation", "استغلال الحمولات وتجميعها", "operations", "transport.view", true, false, true,
            "period_on reference vehicle equipment orders weight_t capacity_t utilization status", """
            SELECT (l.created_at AT TIME ZONE :zone)::date AS period_on,l.reference,v.code AS vehicle,l.equipment,
                (SELECT count(*) FROM transport_load_orders lo WHERE (lo.tenant_id,lo.branch_id,lo.load_id)=(l.tenant_id,l.branch_id,l.id)) AS orders,
                l.total_weight_tonnes AS weight_t,l.capacity_tonnes AS capacity_t,round(100*l.total_weight_tonnes/nullif(l.capacity_tonnes,0),1) AS utilization,
                l.status,l.vehicle_id AS v_id FROM transport_loads l LEFT JOIN transport_resources v
                ON (v.tenant_id,v.branch_id,v.id)=(l.tenant_id,l.branch_id,l.vehicle_id) WHERE l.tenant_id=:tenant AND l.branch_id=:branch
            """),
        report("ROUTE_DISTANCE", "Planned distance and empty running", "المسافات المخططة والمسير الفارغ", "operations", "transport.view", true, false, true,
            "period_on trip vehicle description km empty_km status", """
            SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,t.reference AS trip,v.code AS vehicle,
                r.route_name AS description,r.distance_km AS km,r.empty_km,t.status,t.vehicle_id AS v_id
            FROM transport_routes r JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(r.tenant_id,r.branch_id,r.trip_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            WHERE r.tenant_id=:tenant AND r.branch_id=:branch
            """),
        report("POD_REGISTER", "Shipment tracking and POD register", "سجل تتبع الشحنات وإثبات التسليم", "service", "transport.view", true, true, true,
            "period_on reference customer trip status actual condition proof attachment", """
            SELECT coalesce(p.delivered_at::date,o.delivery_at::date,o.pickup_at::date) AS period_on,
                o.reference,c.name AS customer,t.reference AS trip,o.pickup_location AS pickup,o.delivery_location AS delivery,
                o.delivery_at AS planned,p.delivered_at AS actual,p.condition,p.signature AS proof,p.file_name AS attachment,
                CASE WHEN o.delivery_at IS NULL THEN 'NO_DEADLINE'
                     WHEN p.delivered_at IS NULL THEN 'POD_PENDING'
                     WHEN p.delivered_at<=o.delivery_at THEN 'ON_TIME' ELSE 'LATE' END AS timing,
                CASE WHEN departure.departed_at<=p.delivered_at THEN round(extract(epoch FROM p.delivered_at-departure.departed_at)/3600,2) END AS duration_hours,
                o.status,o.customer_id AS c_id,t.vehicle_id AS v_id
            FROM transport_orders o JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            LEFT JOIN LATERAL (
                SELECT min(e.occurred_at) AS departed_at FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id)=(o.tenant_id,o.branch_id,o.trip_id) AND e.event_type='DEPARTED'
            ) departure ON true WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED')
            """),
        report("DELIVERY_SLA", "Delivery deadline performance", "الالتزام بمواعيد التسليم", "service", "transport.view", true, true, true,
            "period_on reference customer pickup delivery planned actual timing", """
            SELECT coalesce(p.delivered_at::date,o.delivery_at::date,o.pickup_at::date) AS period_on,
                o.reference,c.name AS customer,t.reference AS trip,o.pickup_location AS pickup,o.delivery_location AS delivery,
                o.delivery_at AS planned,p.delivered_at AS actual,p.condition,p.signature AS proof,p.file_name AS attachment,
                CASE WHEN o.delivery_at IS NULL THEN 'NO_DEADLINE'
                     WHEN p.delivered_at IS NULL THEN 'POD_PENDING'
                     WHEN p.delivered_at<=o.delivery_at THEN 'ON_TIME' ELSE 'LATE' END AS timing,
                CASE WHEN departure.departed_at<=p.delivered_at THEN round(extract(epoch FROM p.delivered_at-departure.departed_at)/3600,2) END AS duration_hours,
                o.status,o.customer_id AS c_id,t.vehicle_id AS v_id
            FROM transport_orders o JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            LEFT JOIN LATERAL (
                SELECT min(e.occurred_at) AS departed_at FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id)=(o.tenant_id,o.branch_id,o.trip_id) AND e.event_type='DEPARTED'
            ) departure ON true WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED')
            """),
        report("LANE_TRANSIT", "Observed transit time by lane", "وقت النقل الفعلي حسب المسار", "service", "transport.view", true, true, true,
            "period_on pickup delivery reference trip duration_hours actual", """
            SELECT coalesce(p.delivered_at::date,o.delivery_at::date,o.pickup_at::date) AS period_on,
                o.reference,c.name AS customer,t.reference AS trip,o.pickup_location AS pickup,o.delivery_location AS delivery,
                o.delivery_at AS planned,p.delivered_at AS actual,p.condition,p.signature AS proof,p.file_name AS attachment,
                CASE WHEN o.delivery_at IS NULL THEN 'NO_DEADLINE'
                     WHEN p.delivered_at IS NULL THEN 'POD_PENDING'
                     WHEN p.delivered_at<=o.delivery_at THEN 'ON_TIME' ELSE 'LATE' END AS timing,
                CASE WHEN departure.departed_at<=p.delivered_at THEN round(extract(epoch FROM p.delivered_at-departure.departed_at)/3600,2) END AS duration_hours,
                o.status,o.customer_id AS c_id,t.vehicle_id AS v_id
            FROM transport_orders o JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(o.tenant_id,o.branch_id,o.trip_id)
            LEFT JOIN transport_pods p ON (p.tenant_id,p.branch_id,p.trip_id,p.order_id)=(o.tenant_id,o.branch_id,o.trip_id,o.id)
            LEFT JOIN LATERAL (
                SELECT min(e.occurred_at) AS departed_at FROM transport_events e
                WHERE (e.tenant_id,e.branch_id,e.trip_id)=(o.tenant_id,o.branch_id,o.trip_id) AND e.event_type='DEPARTED'
            ) departure ON true WHERE o.tenant_id=:tenant AND o.branch_id=:branch AND o.status NOT IN ('DRAFT','CANCELLED') AND p.delivered_at IS NOT NULL AND departure.departed_at<=p.delivered_at
            """),
        report("FLEET_READY", "Fleet availability snapshot", "حالة توفر الأسطول", "fleet", "fleet.view", false, false, true,
            "vehicle description kind equipment current_km status reason", """
            SELECT r.code AS vehicle,r.name AS description,r.kind,r.equipment,r.odometer_km AS current_km,
                s.effective_availability AS status,s.readiness_reason AS reason,r.id AS v_id
            FROM fleet_resource_readiness s JOIN transport_resources r
                ON (r.tenant_id,r.branch_id,r.id)=(s.tenant_id,s.branch_id,s.resource_id)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch AND r.kind IN ('VEHICLE','TRAILER')
            """),
        report("VEHICLE_MILEAGE", "Vehicle odometer observations", "قراءات عدادات المركبات", "fleet", "fleet.view", true, false, true,
            "period_on vehicle actual current_km source reference", """
            SELECT (m.measured_at AT TIME ZONE :zone)::date AS period_on,r.code AS vehicle,m.measured_at AT TIME ZONE :zone AS actual,
                m.kilometres AS current_km,m.source,m.reference,m.vehicle_id AS v_id
            FROM fleet_odometer_readings m JOIN transport_resources r
                ON (r.tenant_id,r.branch_id,r.id)=(m.tenant_id,m.branch_id,m.vehicle_id)
            WHERE m.tenant_id=:tenant AND m.branch_id=:branch
            """),
        report("DRIVER_TRIPS", "Driver trip and productivity register", "سجل إنتاجية ورحلات السائقين", "driver", "transport.view", true, false, true,
            "period_on driver trip vehicle status planned eta orders", """
            SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,
                t.reference,t.reference AS trip,v.code AS vehicle,d.name AS driver,t.status,t.planned_dispatch_at AS planned,t.latest_eta AS eta,
                (SELECT count(*) FROM transport_trip_orders x WHERE (x.tenant_id,x.branch_id,x.trip_id)=(t.tenant_id,t.branch_id,t.id)) AS orders,
                t.vehicle_id AS v_id FROM transport_trips t
                LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
                LEFT JOIN transport_resources d ON (d.tenant_id,d.branch_id,d.id)=(t.tenant_id,t.branch_id,t.driver_id)
                WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.driver_id IS NOT NULL
            """),
        report("COMPLIANCE", "Licence, permit and safety due dates", "استحقاق الرخص والتصاريح والسلامة", "fleet", "fleet.view", true, false, false,
            "period_on reference resource kind requirement priority status blocked", """
            SELECT c.due_date AS period_on,c.reference,r.code || ' · ' || r.name AS resource,c.record_type AS kind,
                c.requirement,c.priority,c.status,c.blocking::text AS blocked
            FROM fleet_compliance_records c JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(c.tenant_id,c.branch_id,c.resource_id)
            WHERE c.tenant_id=:tenant AND c.branch_id=:branch
            """),
        report("WORKSHOP", "Workshop work order register", "سجل أوامر عمل الورشة", "care", "fleet_care.view", true, false, true,
            "period_on job vehicle category workshop priority description status", """
            SELECT w.opened_at::date AS period_on,w.code AS job,r.code AS vehicle,w.category,w.status,w.workshop,
                w.description,w.priority,w.severity,w.recovery_required AS recovery,w.breakdown_location AS location,
                w.breakdown_at AS actual,w.target_date AS due,w.vehicle_id AS v_id
            FROM fleet_work_orders w JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
            WHERE w.tenant_id=:tenant AND w.branch_id=:branch
            """),
        report("BREAKDOWNS", "Breakdown and roadside recovery", "الأعطال والإنقاذ على الطريق", "care", "fleet_care.view", true, false, true,
            "period_on job vehicle actual location severity recovery status", """
            SELECT w.opened_at::date AS period_on,w.code AS job,r.code AS vehicle,w.category,w.status,w.workshop,
                w.description,w.priority,w.severity,w.recovery_required AS recovery,w.breakdown_location AS location,
                w.breakdown_at AS actual,w.target_date AS due,w.vehicle_id AS v_id
            FROM fleet_work_orders w JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(w.tenant_id,w.branch_id,w.vehicle_id)
            WHERE w.tenant_id=:tenant AND w.branch_id=:branch AND w.category='BREAKDOWN'
            """),
        report("SERVICE_DUE", "Preventive maintenance schedule", "جدول الصيانة الوقائية", "care", "fleet_care.view", false, false, true,
            "reference vehicle service due due_km current_km status", """
            SELECT s.code AS reference,r.code AS vehicle,s.package AS service,s.due_date AS due,s.due_odometer_km AS due_km,
                r.odometer_km AS current_km,s.status,s.vehicle_id AS v_id
            FROM fleet_service_schedules s JOIN transport_resources r
                ON (r.tenant_id,r.branch_id,r.id)=(s.tenant_id,s.branch_id,s.vehicle_id)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch
            """),
        report("PARTS_STOCK", "Spare parts stock and reorder snapshot", "رصيد قطع الغيار وإعادة الطلب", "care", "fleet_care.view", false, false, false,
            "sku description store bin on_hand reserved available reorder", """
            SELECT p.sku,p.description,s.code AS store,b.bin,b.on_hand,b.reserved,b.on_hand-b.reserved AS available,p.reorder_level AS reorder
            FROM fleet_stock_balances b JOIN fleet_spare_parts p ON (p.tenant_id,p.branch_id,p.id)=(b.tenant_id,b.branch_id,b.part_id)
            JOIN fleet_stores s ON (s.tenant_id,s.branch_id,s.id)=(b.tenant_id,b.branch_id,b.store_id)
            WHERE b.tenant_id=:tenant AND b.branch_id=:branch
            """),
        report("FUEL_FILLS", "Fuel transaction register", "سجل معاملات الوقود", "energy", "fleet_care.view", true, false, true,
            "period_on reference vehicle fuel litres price amount current_km status", """
            SELECT (f.filled_at AT TIME ZONE :zone)::date AS period_on,f.receipt_reference AS reference,r.code AS vehicle,
                f.fuel_type AS fuel,f.litres,f.price_per_litre AS price,f.total_amount AS amount,f.odometer_km AS current_km,
                coalesce(f.review_state,'UNREVIEWED') AS status,f.vehicle_id AS v_id
            FROM fleet_fuel_fills f JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch
            """),
        report("FUEL_IMPORTS", "Fuel card import reconciliation", "تسوية استيراد بطاقات الوقود", "energy", "fleet_care.view", true, false, false,
            "period_on reference source imported duplicates", """
            SELECT (created_at AT TIME ZONE :zone)::date AS period_on,statement_reference AS reference,provider AS source,
                posted_count AS imported,duplicate_count AS duplicates
            FROM fleet_fuel_imports WHERE tenant_id=:tenant AND branch_id=:branch
            """),
        report("TYRE_FITMENTS", "Tyre register and fitment history", "سجل الإطارات وتاريخ التركيب", "energy", "fleet_care.view", true, false, true,
            "period_on tyre model vehicle wheel tread condition status", """
            SELECT coalesce(f.mounted_on,t.purchased_on) AS period_on,t.serial AS tyre,t.brand_model AS model,r.code AS vehicle,
                f.position AS wheel,t.last_tread_mm AS tread,t.last_condition AS condition,
                CASE WHEN f.removed_on IS NOT NULL THEN 'REMOVED' ELSE t.status END AS status,f.vehicle_id AS v_id
            FROM fleet_tyres t LEFT JOIN fleet_tyre_fitments f ON (f.tenant_id,f.branch_id,f.tyre_id)=(t.tenant_id,t.branch_id,t.id)
            LEFT JOIN transport_resources r ON (r.tenant_id,r.branch_id,r.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch
            """),
        report("TYRE_INSPECTIONS", "Tyre inspection history", "سجل فحوصات الإطارات", "energy", "fleet_care.view", true, false, false,
            "period_on tyre model tread condition due", """
            SELECT i.inspected_on AS period_on,t.serial AS tyre,t.brand_model AS model,i.tread_mm AS tread,i.condition,i.next_inspection_on AS due
            FROM fleet_tyre_inspections i JOIN fleet_tyres t ON (t.tenant_id,t.branch_id,t.id)=(i.tenant_id,i.branch_id,i.tyre_id)
            WHERE i.tenant_id=:tenant AND i.branch_id=:branch
            """),
        report("INVOICES", "Customer invoice and credit register", "سجل الفواتير والإشعارات الدائنة", "commercial", "finance.view", true, true, false,
            "period_on reference customer kind status net tax total currency due", """
            SELECT i.invoice_on AS period_on,i.reference,i.customer_name AS customer,i.document_type AS kind,i.status,
                i.net_amount AS net,i.tax_amount AS tax,i.total_amount AS total,i.currency,i.due_on AS due,i.customer_id AS c_id
            FROM commercial_invoices i WHERE i.tenant_id=:tenant AND i.branch_id=:branch
            """),
        report("SETTLEMENTS", "Driver and carrier settlement register", "سجل تسويات السائقين والناقلين", "commercial", "finance.view", true, false, true,
            "period_on reference trip payee kind basis net currency status", """
            SELECT s.service_on AS period_on,s.reference,t.reference AS trip,s.payee_name AS payee,s.payee_type AS kind,s.pay_basis AS basis,
                s.net_amount AS net,s.currency,s.status,s.vehicle_id AS v_id
            FROM commercial_settlements s JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
            WHERE s.tenant_id=:tenant AND s.branch_id=:branch
            """),
        report("COST_LEDGER", "Allocated cost entries", "بنود التكلفة الموزعة", "commercial", "finance.view", true, false, true,
            "period_on reference trip vehicle category kind source amount", """
            SELECT f.incurred_on AS period_on,f.reference,t.reference AS trip,v.code AS vehicle,f.category,
                f.kind,f.source_type AS source,f.amount,f.vehicle_id AS v_id
            FROM commercial_cost_facts f
            LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(f.tenant_id,f.branch_id,f.trip_id)
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(f.tenant_id,f.branch_id,f.vehicle_id)
            WHERE f.tenant_id=:tenant AND f.branch_id=:branch
            """),
        report("COST_VARIANCE", "Trip cost versus estimate", "تكاليف الرحلات مقارنة بالتقديرات", "commercial", "finance.view", true, false, true,
            "period_on trip vehicle estimated posted variance", """
            SELECT coalesce(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE :zone)::date) AS period_on,
                t.reference AS trip,v.code AS vehicle,coalesce(sum(f.amount) FILTER(WHERE f.kind='ESTIMATE'),0) AS estimated,
                coalesce(sum(f.amount) FILTER(WHERE f.kind='ACTUAL'),0) AS posted,
                coalesce(sum(f.amount) FILTER(WHERE f.kind='ACTUAL'),0)-coalesce(sum(f.amount) FILTER(WHERE f.kind='ESTIMATE'),0) AS variance,
                t.vehicle_id AS v_id FROM transport_trips t
            LEFT JOIN commercial_cost_facts f ON (f.tenant_id,f.branch_id,f.trip_id)=(t.tenant_id,t.branch_id,t.id) AND f.bucket='TRIP'
            LEFT JOIN transport_resources v ON (v.tenant_id,v.branch_id,v.id)=(t.tenant_id,t.branch_id,t.vehicle_id)
            WHERE t.tenant_id=:tenant AND t.branch_id=:branch AND t.status<>'CANCELLED'
            GROUP BY t.id,v.code
            """),
        report("CUSTOMER_REQUESTS", "Customer portal request register", "سجل طلبات بوابة العملاء", "service", "digital.view", true, true, false,
            "period_on reference customer pickup delivery cargo service status", """
            SELECT (r.created_at AT TIME ZONE :zone)::date AS period_on,r.reference,c.name AS customer,r.pickup_location AS pickup,
                r.delivery_location AS delivery,r.cargo_description AS cargo,r.service_type AS service,r.status,r.customer_id AS c_id
            FROM digital_customer_requests r JOIN transport_customers c ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.customer_id)
            WHERE r.tenant_id=:tenant AND r.branch_id=:branch
            """),
        report("CARRIER_TENDERS", "Carrier tender activity", "نشاط عطاءات الناقلين", "service", "digital.view", true, false, false,
            "period_on reference trip pickup delivery equipment weight_t planned status", """
            SELECT d.pickup_at::date AS period_on,d.reference,t.reference AS trip,d.origin AS pickup,d.destination AS delivery,
                d.equipment,d.weight_tonnes AS weight_t,d.response_due_at AS planned,d.status
            FROM digital_carrier_tenders d JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(d.tenant_id,d.branch_id,d.trip_id)
            WHERE d.tenant_id=:tenant AND d.branch_id=:branch
            """)
    );

    static final List<Report> REPORTS = Stream.of(CORE_REPORTS, AnalyticsReportAdditions.reports(), TransezReportSources.reports())
        .flatMap(List::stream).toList();

    static Report find(String id) {
        return REPORTS.stream().filter(report -> report.id().equals(id)).findFirst()
            .orElseThrow(() -> AnalyticsReports.invalid("Unknown report source"));
    }

    static Report report(String id, String title, String titleAr, String group, String permission,
                                 boolean dated, boolean customer, boolean vehicle, String cols, String sql) {
        return new Report(id,title,titleAr,group,permission,dated,customer,vehicle,
            Arrays.stream(cols.split(" ")).map(key -> Objects.requireNonNull(COLUMNS.get(key), key)).toList(),sql);
    }

    record Column(String key, String title, String titleAr, String kind) { }

    record Report(String id, String title, String titleAr, String group, String permission,
                  boolean dated, boolean customer, boolean vehicle, List<Column> columns, String sql) {
        Definition metadata() {
            return new Definition(id,title,titleAr,group,dated,customer,vehicle,columns);
        }
    }

    record Definition(String id, String title, String titleAr, String group, boolean dated,
                      boolean customer, boolean vehicle, List<Column> columns) { }
}
