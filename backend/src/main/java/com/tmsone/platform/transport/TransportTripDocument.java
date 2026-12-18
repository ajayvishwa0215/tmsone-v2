package com.tmsone.platform.transport;

import static com.tmsone.platform.documents.TmsOnePdf.bodyField;
import static com.tmsone.platform.documents.TmsOnePdf.record;

import com.tmsone.platform.documents.DocumentSource;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.documents.TmsOnePdf;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
final class TransportTripDocument implements DocumentSource {
    private static final Map<String,Object> SAMPLE = Map.of("route", Map.of("routeName", ""), "reference", "");
    private static final List<Field> FIELDS = DocumentSource.catalog(
        document(SAMPLE, false),
        Map.of("plannedDispatchAt", "DATETIME", "latestEta", "DATETIME", "quantity", "NUMBER",
            "weightTonnes", "NUMBER", "distanceKm", "NUMBER", "durationMinutes", "NUMBER", "emptyKm", "NUMBER"),
        new Field("customerName", "Customer", "العميل", "TEXT"),
        new Field("notes", "Trip notes", "ملاحظات الرحلة", "TEXT"));

    private final TenantAccess access;
    private final TransportPlanning planning;
    private final JdbcTemplate jdbc;

    TransportTripDocument(TenantAccess access, TransportPlanning planning, JdbcTemplate jdbc) {
        this.access = access;
        this.planning = planning;
        this.jdbc = jdbc;
    }

    @Override public Set<DocumentType> types() { return Set.of(DocumentType.TRIP_SHEET); }

    @Override public List<Field> fields(DocumentType type) { return FIELDS; }

    @Override public List<TmsOnePdf.BodySection> bodySections(DocumentType type) { return document(SAMPLE, false).bodySections(); }

    @Override
    public List<RecordChoice> records(CurrentUser user, UUID tenant, UUID branch, DocumentType type, String search) {
        access.requireBranchPermission(user, tenant, branch, "transport.view");
        String term = DocumentSource.searchTerm(search);
        return jdbc.query("""
            SELECT id,reference,cargo_description FROM transport_trips
            WHERE tenant_id=? AND branch_id=?
              AND strpos(lower(concat_ws(' ',reference,cargo_description)),lower(?))>0
            ORDER BY created_at DESC,reference DESC LIMIT 60
            """, (rs, row) -> new RecordChoice(rs.getObject("id", UUID.class), rs.getString("reference"),
                rs.getString("cargo_description")), tenant, branch, term);
    }

    @Override
    public PrintRecord read(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID id, boolean arabic) {
        access.requireBranchPermission(user, tenant, branch, "transport.view");
        var trip = planning.trip(new TransportScope(tenant, branch, user.id()), id);
        var values = new LinkedHashMap<>(trip);
        values.putAll(record(trip, "route"));
        var orders = TmsOnePdf.records(trip, "orders");
        var customers = orders.stream().map(order -> (UUID) order.get("customerId")).distinct().toList();
        UUID customer = customers.size() == 1 ? customers.getFirst() : null;
        if (customer != null) values.put("customerName", orders.getFirst().get("customerName"));
        return new PrintRecord(document(trip, arabic), values, customer, "tmsOne.ai-trip-" + trip.get("reference") + ".pdf");
    }

    private static TmsOnePdf.Document document(Map<String,Object> trip, boolean arabic) {
        var doc = TmsOnePdf.document(arabic, true, "Multi-leg trip sheet", "بيان الرحلة متعددة المحطات", trip.get("reference"))
            .bodyDetails("tripDetails", "Trip details", "تفاصيل الرحلة", trip,
                bodyField("status", "Trip status", "حالة الرحلة"), bodyField("purpose", "Trip purpose", "الغرض من الرحلة"),
                bodyField("vehicleName", "Vehicle", "المركبة"), bodyField("trailerName", "Trailer", "المقطورة"),
                bodyField("driverName", "Driver", "السائق"), bodyField("helperName", "Co-driver", "السائق المشارك"),
                bodyField("awardedCarrierName", "Carrier", "الناقل"), bodyField("equipment", "Equipment", "المعدات"),
                bodyField("plannedDispatchAt", "Planned dispatch", "وقت الانطلاق المخطط"), bodyField("latestEta", "Latest ETA", "أحدث وقت وصول متوقع"),
                bodyField("quantity", "Cargo quantity", "كمية الحمولة"), bodyField("unit", "Unit", "الوحدة"),
                bodyField("weightTonnes", "Cargo weight (t)", "وزن الحمولة (طن)"), bodyField("cargoDescription", "Cargo description", "وصف الحمولة"),
                bodyField("carrierTenderReference", "Carrier tender", "مرجع طلب عرض النقل", false, false));
        var route = record(trip, "route");
        if (!route.isEmpty()) {
            doc.bodyDetails("routeDetails", "Route details", "تفاصيل المسار", route,
                bodyField("routeName", "Route", "المسار"), bodyField("distanceKm", "Distance (km)", "المسافة (كم)"),
                bodyField("durationMinutes", "Duration (min)", "المدة (دقيقة)"),
                bodyField("emptyKm", "Empty distance (km)", "المسافة بدون حمولة (كم)"));
        }
        return doc.bodyRecords("stops", "Stops and instructions", "المحطات والتعليمات", TmsOnePdf.records(trip, "stops"),
                bodyField("sequence", "Stop", "المحطة", true, true), bodyField("type", "Type", "النوع"),
                bodyField("location", "Location", "الموقع", true, true),
                bodyField("appointmentAt", "Appointment", "الموعد"), bodyField("loadAction", "Load action", "إجراء التحميل"),
                bodyField("contact", "Contact", "جهة الاتصال"), bodyField("instructions", "Instructions", "التعليمات"),
                bodyField("status", "Status", "الحالة"), bodyField("completedAt", "Completed", "وقت الإنجاز"),
                bodyField("dwellMinutes", "Dwell (min)", "مدة التوقف (دقيقة)", false, false),
                bodyField("quantity", "Stop quantity", "الكمية في المحطة", false, false),
                bodyField("arrivedAt", "Arrived", "وقت الوصول", false, false))
            .bodyRecords("linkedOrders", "Linked orders", "الطلبات المرتبطة", TmsOnePdf.records(trip, "orders"),
                bodyField("reference", "Order", "الطلب", true, true), bodyField("customerName", "Customer", "العميل"),
                bodyField("pickupLocation", "Pickup", "الاستلام"), bodyField("deliveryLocation", "Delivery", "التسليم"),
                bodyField("status", "Status", "الحالة"), bodyField("weightTonnes", "Weight (t)", "الوزن (طن)"))
            .note("Trip notes", "ملاحظات الرحلة", trip.get("notes"));
    }
}
