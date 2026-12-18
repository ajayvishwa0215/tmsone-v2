package com.tmsone.platform.digital;

import static com.tmsone.platform.documents.TmsOnePdf.bodyField;

import com.tmsone.platform.documents.DocumentSource;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.documents.TmsOnePdf;
import com.tmsone.platform.iam.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class CarrierAwardPrintSource implements DocumentSource {
    private static final String AWARD = """
        FROM digital_carrier_awards a
        JOIN digital_carrier_tenders n ON (n.tenant_id,n.branch_id,n.id)=(a.tenant_id,a.branch_id,a.tender_id)
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(a.tenant_id,a.branch_id,a.carrier_id)
        JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(a.tenant_id,a.branch_id,a.trip_id)
        WHERE a.tenant_id=:tenant AND a.branch_id=:branch AND a.status='AWARDED'
        """;
    private static final TmsOnePdf.Document SAMPLE = document(false,Map.of(),List.of());
    private static final List<Field> FIELDS = DocumentSource.catalog(SAMPLE, Map.of(
        "amount","MONEY","awardedAt","DATE","pickupAt","DATE","weightTonnes","NUMBER"));
    private static final List<TmsOnePdf.BodySection> SECTIONS = SAMPLE.bodySections();
    private final DigitalAccess access;
    private final DigitalCarrierStore store;

    CarrierAwardPrintSource(DigitalAccess access, DigitalCarrierStore store) {
        this.access = access;
        this.store = store;
    }

    @Override public Set<DocumentType> types() { return Set.of(DocumentType.CARRIER_AWARD); }

    @Override public List<Field> fields(DocumentType type) { return FIELDS; }

    @Override public List<TmsOnePdf.BodySection> bodySections(DocumentType type) { return SECTIONS; }

    @Override
    @Transactional(readOnly=true)
    public List<RecordChoice> records(CurrentUser user, UUID tenant, UUID branch, DocumentType type, String search) {
        var scope = access.require(user,tenant,branch,"view",null);
        return DocumentSource.choices(store.rows(scope, """
            SELECT a.id,n.reference,concat_ws(' · ',c.name,t.reference) AS description
            """ + AWARD + """
              AND strpos(lower(concat_ws(' ',n.reference,c.name,t.reference)),lower(:search))>0
            ORDER BY a.awarded_at DESC,a.id LIMIT 60
            """, "search", DocumentSource.searchTerm(search)));
    }

    @Override
    @Transactional(readOnly=true)
    public PrintRecord read(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID id, boolean arabic) {
        var scope = access.require(user,tenant,branch,"view",null);
        var values = store.one(scope, """
            SELECT n.reference,a.trip_id,t.reference AS trip_reference,c.name AS carrier_name,c.contact_name,c.email,
                c.phone,n.origin,n.destination,n.cargo_summary,n.weight_tonnes,n.equipment,
                a.amount,a.currency,a.awarded_at,a.pickup_at,a.vehicle_reference,n.requirements,a.notes
            """ + AWARD + " AND a.id=:award", "Carrier award", "award",id);
        if (values.get("awardedAt") instanceof Instant date) values.put("awardedAt", date.atZone(scope.timezone()).toLocalDateTime());
        values.put("timezone",scope.timezone().getId());
        var stops = store.rows(scope, """
            SELECT sequence,type,location,appointment_at::text AS appointment_at,instructions FROM transport_stops
            WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:trip ORDER BY sequence
            ""","trip",values.get("tripId"));
        return new PrintRecord(document(arabic,values,stops),values,null,"tmsOne.ai-carrier-award-" + values.get("reference") + ".pdf");
    }

    private static TmsOnePdf.Document document(boolean arabic, Map<String,Object> values, List<Map<String,Object>> stops) {
        return TmsOnePdf.document(arabic,false,"Carrier award confirmation","تأكيد ترسية الناقل",values.get("reference"))
            .bodyDetails("awardDetails","Award details","بيانات الترسية",values,
                bodyField("carrierName","Carrier","الناقل",true,true),
                bodyField("tripReference","Trip reference","مرجع الرحلة",true,true),
                bodyField("contactName","Contact name","اسم جهة الاتصال"),
                bodyField("email","Contact email","البريد الإلكتروني"),
                bodyField("phone","Phone","الهاتف"),
                bodyField("awardedAt","Award date","تاريخ الترسية",true,true),
                bodyField("origin","Origin","المنشأ"),
                bodyField("destination","Destination","الوجهة"),
                bodyField("pickupAt","Agreed pickup","الاستلام المتفق عليه",true,true),
                bodyField("vehicleReference","Vehicle reference","مرجع المركبة"),
                bodyField("equipment","Equipment","نوع المركبة"),
                bodyField("cargoSummary","Cargo","البضائع"),
                bodyField("weightTonnes","Weight (t)","الوزن (طن)"),
                bodyField("amount","Awarded amount","مبلغ الترسية",true,true),
                bodyField("currency","Currency","العملة",true,true))
            .bodyRecords("awardStops","Trip stops","محطات الرحلة",stops,
                bodyField("sequence","Stop","المحطة",true,true),
                bodyField("type","Type","النوع"),
                bodyField("location","Location","الموقع",true,true),
                bodyField("appointmentAt","Appointment","الموعد"),
                bodyField("instructions","Instructions","التعليمات",false,false))
            .note("requirements","Transport requirements","متطلبات النقل",values.get("requirements"))
            .note("notes","Award notes","ملاحظات الترسية",values.get("notes"));
    }
}
