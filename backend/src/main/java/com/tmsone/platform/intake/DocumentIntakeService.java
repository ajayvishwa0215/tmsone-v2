package com.tmsone.platform.intake;

import static com.tmsone.platform.intake.DocumentIntakeFields.*;

import com.tmsone.platform.commercial.IntakeCarrierInvoiceDraft;
import com.tmsone.platform.commercial.MainLegCarrierSettlement;
import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalFiles.FileData;
import com.tmsone.platform.digital.IntakeDeliveryEvidence;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.intake.DocumentIntakeExtract.SourceFile;
import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.transport.IntakeOrderDraft;
import com.tmsone.platform.transport.TransportInputs.MasterLinks;
import com.tmsone.platform.transport.TransportInputs.OrderInput;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
class DocumentIntakeService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String,String>> REVIEWED_TYPE = new TypeReference<>() {};
    private static final String SUMMARY = """
        id,kind,status,version,filename,media_type,page_count,related_id,result_id,result_reference,
        rejection_reason,created_at,updated_at
        """;
    private static final String SCOPE = " tenant_id=:tenant AND branch_id=:branch AND kind=:kind ";
    private final NamedParameterJdbcTemplate db;
    private final DocumentIntakeExtract extract;
    private final IntakeOrderDraft orders;
    private final IntakeDeliveryEvidence deliveries;
    private final IntakeCarrierInvoiceDraft invoices;
    private final MainLegCarrierSettlement mainLegSettlements;
    private final MasterCatalog masters;
    private final CarrierInvoiceAudit carrierAudits;

    DocumentIntakeService(NamedParameterJdbcTemplate db,DocumentIntakeExtract extract,IntakeOrderDraft orders,
            IntakeDeliveryEvidence deliveries,IntakeCarrierInvoiceDraft invoices,MainLegCarrierSettlement mainLegSettlements,
            MasterCatalog masters,CarrierInvoiceAudit carrierAudits) {
        this.db = db;
        this.extract = extract;
        this.orders = orders;
        this.deliveries = deliveries;
        this.invoices = invoices;
        this.mainLegSettlements = mainLegSettlements;
        this.masters = masters;
        this.carrierAudits = carrierAudits;
    }

    List<Entry> register(Scope scope,Kind kind) {
        return db.query("SELECT "+SUMMARY+" FROM document_intake WHERE "+SCOPE+" ORDER BY updated_at DESC,id LIMIT 250",
            params(scope,kind),(row,n) -> entry(row));
    }

    Detail detail(Scope scope,Kind kind,UUID id) {
        return db.query("SELECT "+SUMMARY+",extraction,reviewed_fields,carrier_audit FROM document_intake WHERE "+SCOPE+" AND id=:id",
            params(scope,kind).addValue("id",id),(row,n) -> new Detail(entry(row),
                JSON.readValue(row.getString("extraction"),Extraction.class),JSON.readValue(row.getString("reviewed_fields"),REVIEWED_TYPE),
                row.getString("carrier_audit") == null ? null : JSON.readValue(row.getString("carrier_audit"),CarrierInvoiceAudit.Report.class)))
            .stream().findFirst().orElseThrow(DocumentIntakeService::missing);
    }

    List<ReviewVersion> history(Scope scope,Kind kind,UUID id) {
        detail(scope,kind,id);
        return db.query("""
            SELECT r.version,r.action,r.fields,r.related_id,r.reason,r.recorded_at,u.display_name
            FROM document_intake_reviews r JOIN app_users u ON u.id=r.actor_id
            WHERE r.tenant_id=:tenant AND r.branch_id=:branch AND r.intake_id=:id
            ORDER BY r.version DESC LIMIT 100
            """,params(scope,kind).addValue("id",id),(row,n) ->
                new ReviewVersion(row.getInt("version"),row.getString("action"),
                    JSON.readValue(row.getString("fields"),REVIEWED_TYPE),row.getObject("related_id",UUID.class),
                    row.getString("reason"),row.getString("display_name"),row.getObject("recorded_at",OffsetDateTime.class)));
    }

    @Transactional
    public UploadResult upload(Scope scope,Kind kind,FileData file) {
        byte[] checksum = checksum(file.bytes());
        var parameters = params(scope,kind).addValue("checksum",checksum);
        var previous = findDuplicate(parameters);
        if (previous != null) return duplicate(scope,kind,previous);
        var pages = extract.read(new SourceFile(file.filename(),file.contentType(),file.bytes()));
        var extraction = DocumentIntakeFields.extract(kind,pages,scope.timezone(),scope.currency());
        var created = db.query("""
            INSERT INTO document_intake(tenant_id,branch_id,kind,filename,media_type,checksum,payload,page_count,extraction,created_by)
            VALUES(:tenant,:branch,:kind,:filename,:media,:checksum,:payload,:pages,cast(:extraction AS jsonb),:actor)
            ON CONFLICT DO NOTHING RETURNING id
            """,parameters.addValue("filename",file.filename()).addValue("media",file.contentType())
                .addValue("payload",file.bytes()).addValue("pages",pages.count())
                .addValue("extraction",JSON.writeValueAsString(extraction)),(row,n) -> row.getObject("id",UUID.class));
        if (created.isEmpty()) return duplicate(scope,kind,findDuplicate(parameters));
        UUID id = created.getFirst();
        audit(scope,kind,id,"uploaded",List.of());
        return new UploadResult(false,detail(scope,kind,id));
    }

    List<Link> links(Scope scope,Kind kind,String query) {
        String selection = switch(kind) {
            case ORDER -> """
                SELECT id,code AS key,name AS description FROM transport_customers
                WHERE tenant_id=:tenant AND branch_id=:branch AND active
                """;
            case DELIVERY_NOTE -> """
                SELECT id,reference AS key,pickup_location || ' → ' || delivery_location AS description FROM transport_orders
                WHERE tenant_id=:tenant AND branch_id=:branch AND status<>'CANCELLED'
                """;
            case CARRIER_INVOICE -> """
                SELECT id,reference AS key,coalesce(cargo_description,'') AS description,null::varchar AS leg_mode
                FROM transport_trips WHERE tenant_id=:tenant AND branch_id=:branch AND status IN ('DELIVERED','CLOSED')
                UNION ALL
                SELECT o.id,m.booking_reference,o.reference || ' · ' || m.operator_name || ' · ' || m.service_reference,m.mode
                FROM transport_multimodal_shipments m
                JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(m.tenant_id,m.branch_id,m.order_id)
                WHERE m.tenant_id=:tenant AND m.branch_id=:branch AND o.status<>'CANCELLED'
                """;
        };
        return db.query("SELECT * FROM ("+selection+") records WHERE :search='' OR "
            +"strpos(lower(key || ' ' || description),lower(:search))>0 ORDER BY key LIMIT 100",
            params(scope,kind).addValue("search",query.strip()),(row,n) ->
                new Link(row.getObject("id",UUID.class),row.getString("key"),row.getString("description"),
                    kind == Kind.CARRIER_INVOICE ? row.getString("leg_mode") : null));
    }

    FileData source(Scope scope,Kind kind,UUID id) {
        return db.query("SELECT filename,media_type,payload FROM document_intake WHERE "+SCOPE+" AND id=:id",
            params(scope,kind).addValue("id",id),(row,n) ->
                new FileData(row.getString("filename"),row.getString("media_type"),row.getBytes("payload")))
            .stream().findFirst().orElseThrow(DocumentIntakeService::missing);
    }

    byte[] preview(Scope scope,Kind kind,UUID id,int page) {
        var file = source(scope,kind,id);
        return extract.preview(new SourceFile(file.filename(),file.contentType(),file.bytes()),page);
    }

    @Transactional
    public Detail extractAgain(Scope scope,Kind kind,UUID id,int version) {
        requireReview(detail(scope,kind,id).record(),version);
        var file = source(scope,kind,id);
        var pages = extract.read(new SourceFile(file.filename(),file.contentType(),file.bytes()));
        var next = DocumentIntakeFields.extract(kind,pages,scope.timezone(),scope.currency());
        requireReview(lock(scope,kind,id),version);
        db.update("""
            UPDATE document_intake SET extraction=cast(:extraction AS jsonb),page_count=:pages,version=version+1,updated_at=now()
            WHERE
            """+SCOPE+" AND id=:id",params(scope,kind).addValue("id",id)
                .addValue("pages",pages.count()).addValue("extraction",JSON.writeValueAsString(next)));
        audit(scope,kind,id,"reextracted",List.of());
        return detail(scope,kind,id);
    }

    @Transactional
    public Detail review(Scope scope,Kind kind,UUID id,Review input) {
        Entry before = lock(scope,kind,id);
        requireReview(before,input.version());
        Map<String,String> values = reviewValues(kind,input.fields());
        CarrierInvoiceAudit.Report carrierAudit = null;
        switch (kind) {
            case ORDER -> {
                orderLocations(scope,values);
                requireActiveCustomer(scope,input.relatedId());
            }
            case DELIVERY_NOTE -> {
                deliveryOrderReference(scope,input.relatedId(),values);
                selectedLocation(scope,values,"deliveryLocationId","delivery");
            }
            case CARRIER_INVOICE -> {
                invoiceTripReference(scope,input.relatedId(),values);
                UUID carrier = carrierMapping(scope,values,false);
                carrierAudit = carrierAudits.inspect(scope,input.relatedId(),carrier,values,false);
            }
        }
        db.update("UPDATE document_intake SET reviewed_fields=cast(:fields AS jsonb),related_id=:related,"
            +"carrier_audit=cast(:carrierAudit AS jsonb),version=version+1,reviewed_by=:actor,updated_at=now() WHERE "+SCOPE+" AND id=:id",
            params(scope,kind).addValue("id",id).addValue("fields",JSON.writeValueAsString(values)).addValue("related",input.relatedId())
                .addValue("carrierAudit",carrierAudit == null ? null : JSON.writeValueAsString(carrierAudit)));
        recordReview(scope,kind,id,before.version()+1,"CORRECTION",values,input.relatedId(),null);
        audit(scope,kind,id,"review_saved",List.copyOf(values.keySet()));
        return detail(scope,kind,id);
    }

    @Transactional
    public CarrierInvoiceAudit.Report inspectCarrierInvoice(Scope scope,Kind kind,UUID id,Review input) {
        if (kind != Kind.CARRIER_INVOICE) throw missing();
        requireReview(detail(scope,kind,id).record(),input.version());
        Map<String,String> values = reviewValues(kind,input.fields());
        invoiceTripReference(scope,input.relatedId(),values);
        UUID carrier = carrierMapping(scope,values,false);
        return carrierAudits.inspect(scope,input.relatedId(),carrier,values,false);
    }

    @Transactional
    public Detail approve(CurrentUser user,Scope scope,Kind kind,UUID id,Review input) {
        Entry before = lock(scope,kind,id);
        if ("APPROVED".equals(before.status())) return detail(scope,kind,id);
        requireReview(before,input.version());
        Map<String,String> values = reviewValues(kind,input.fields());
        UUID related = input.relatedId();
        if (related == null) throw bad("Choose a matching branch record before approving.");
        CarrierInvoiceAudit.Report carrierAudit = null;
        UUID invoiceCarrier = null;
        boolean mainLeg = false;
        if (kind == Kind.CARRIER_INVOICE) {
            mainLeg = carrierAudits.isMainLeg(scope,related) || before.relatedId() != null
                && !before.relatedId().equals(related) && carrierAudits.isMainLeg(scope,before.relatedId());
            if (!mainLeg) invoiceTripReference(scope,related,values);
            invoiceCarrier = carrierMapping(scope,values,true);
            if (mainLeg) {
                carrierAudit = verifyMainLegReview(scope,id,input,invoiceCarrier,values);
            } else {
                carrierAudit = carrierAudits.inspect(scope,related,invoiceCarrier,values,Boolean.TRUE.equals(input.auditAcknowledged()));
                checkAuditAcknowledgement(input,carrierAudit);
            }
        }
        Result result = switch (kind) {
            case ORDER -> order(scope,related,values);
            case DELIVERY_NOTE -> delivery(scope,kind,id,related,values);
            case CARRIER_INVOICE -> mainLeg
                ? mainLegInvoice(scope,id,related,invoiceCarrier,carrierAudit,values)
                : invoice(user,scope,related,invoiceCarrier,values);
        };
        db.update("""
            UPDATE document_intake SET reviewed_fields=cast(:fields AS jsonb),related_id=:related,
                carrier_audit=cast(:carrierAudit AS jsonb),status='APPROVED',result_id=:result,result_reference=:reference,
                version=version+1,reviewed_by=:actor,updated_at=now()
            WHERE
            """+SCOPE+" AND id=:id",params(scope,kind).addValue("id",id).addValue("fields",JSON.writeValueAsString(values))
            .addValue("related",related).addValue("result",result.id()).addValue("reference",result.reference())
            .addValue("carrierAudit",carrierAudit == null ? null : JSON.writeValueAsString(carrierAudit)));
        recordReview(scope,kind,id,before.version()+1,"APPROVED",values,related,null);
        audit(scope,kind,id,"approved",List.copyOf(values.keySet()));
        return detail(scope,kind,id);
    }

    @Transactional
    public Detail reject(Scope scope,Kind kind,UUID id,Reject input) {
        Entry before = lock(scope,kind,id);
        requireReview(before,input.version());
        String reason = input.reason() == null ? "" : input.reason().strip();
        if (reason.isEmpty()) throw bad("Enter a reason for rejecting the document.");
        Map<String,String> reviewed = detail(scope,kind,id).reviewedFields();
        db.update("""
            UPDATE document_intake SET status='REJECTED',rejection_reason=:reason,
                version=version+1,reviewed_by=:actor,updated_at=now() WHERE
                """+SCOPE+" AND id=:id",params(scope,kind).addValue("id",id).addValue("reason",reason));
        recordReview(scope,kind,id,before.version()+1,"REJECTED",reviewed,before.relatedId(),reason);
        audit(scope,kind,id,"rejected",List.of());
        return detail(scope,kind,id);
    }

    private Result order(Scope scope,UUID customer,Map<String,String> fields) {
        MasterLinks locations = orderLocations(scope,fields);
        var request = new OrderInput(customer,required(fields,"reference",120),required(fields,"pickup",240),
            required(fields,"delivery",240),dateTime(fields,"pickupAt",true),dateTime(fields,"deliveryAt",false),
            required(fields,"cargo",500),number(fields,"quantity",3,11,true),
            required(fields,"unit",40).toUpperCase(Locale.ROOT),number(fields,"weight",3,9,false),
            required(fields,"equipment",40).toUpperCase(Locale.ROOT),required(fields,"service",40).toUpperCase(Locale.ROOT),
            number(fields,"rate",2,14,false),null,null,"STANDARD",optional(fields,"instructions"),"DRAFT",locations);
        return result(orders.create(scope.tenant(),scope.branch(),scope.actor(),request));
    }

    private MasterLinks orderLocations(Scope scope,Map<String,String> fields) {
        var pickup = selectedLocation(scope,fields,"pickupLocationId","pickup");
        var delivery = selectedLocation(scope,fields,"deliveryLocationId","delivery");
        return pickup == null && delivery == null ? null : new MasterLinks(
            pickup == null ? null : pickup.id(),delivery == null ? null : delivery.id(),null,null,null,null,null);
    }

    private void requireActiveCustomer(Scope scope,UUID id) {
        if (id == null) return;
        Boolean active = db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM transport_customers
                WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND active)
            """,params(scope,Kind.ORDER).addValue("id",id),Boolean.class);
        if (!Boolean.TRUE.equals(active)) throw bad("Choose an active customer in this branch.");
    }

    private MasterCatalog.Entry selectedLocation(Scope scope,Map<String,String> fields,String key,String textField) {
        String value = optional(fields,key);
        if (value == null) {
            fields.remove(key);
            return null;
        }
        UUID id;
        try {
            id = UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw bad("Choose a valid master location in this branch.");
        }
        if (!id.toString().equalsIgnoreCase(value)) throw bad("Choose a valid master location in this branch.");
        var location = masters.requireActive(scope.tenant(),scope.branch(),id,"LOCATION");
        fields.put(key,id.toString());
        if (optional(fields,textField) == null) fields.put(textField,location.name());
        return location;
    }

    private String deliveryOrderReference(Scope scope,UUID order,Map<String,String> fields) {
        if (order == null) return null;
        String orderReference = db.query("""
            SELECT reference FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch AND id=:related AND status<>'CANCELLED'
            """,params(scope,Kind.DELIVERY_NOTE).addValue("related",order),(row,n) -> row.getString(1)).stream().findFirst()
            .orElseThrow(() -> bad("Choose a delivery order in this branch."));
        if (optional(fields,"orderReference") == null) fields.put("orderReference",orderReference);
        return orderReference;
    }

    private Result delivery(Scope scope,Kind kind,UUID id,UUID order,Map<String,String> fields) {
        String reference = required(fields,"reference",120);
        String orderReference = deliveryOrderReference(scope,order,fields);
        var location = selectedLocation(scope,fields,"deliveryLocationId","delivery");
        var note = new StringBuilder(orderReference);
        String site = location == null ? optional(fields,"delivery") : location.code()+" · "+location.name();
        if (site != null) note.append('\n').append("Delivery location: ").append(site);
        var address = optional(fields,"deliveryAddress");
        if (address != null) note.append('\n').append("Delivery address: ").append(address);
        for (String key : List.of("receiver","deliveredAt","quantity","instructions")) {
            var value = optional(fields,key);
            if (value != null) note.append('\n').append(value);
        }
        String notes = note.length() <= 2000 ? note.toString() : note.substring(0,2000);
        UUID result = deliveries.attach(scope,order,"Delivery note · "+reference,notes,source(scope,kind,id));
        return new Result(result,orderReference+" · "+reference);
    }

    private Result invoice(CurrentUser user,Scope scope,UUID trip,UUID carrier,Map<String,String> fields) {
        var evidence = new StringBuilder("Document intake");
        var date = optional(fields,"invoiceDate");
        if (date != null) evidence.append(" · ").append(date);
        var instructions = optional(fields,"instructions");
        if (instructions != null) evidence.append('\n').append(instructions);
        var created = invoices.create(user,scope.tenant(),scope.branch(),trip,carrier,required(fields,"carrier",180),
            required(fields,"currency",3).toUpperCase(Locale.ROOT),required(fields,"reference",120),
            number(fields,"netAmount",2,10,true),evidence.substring(0,Math.min(2000,evidence.length())));
        Object settlement = created.get("settlement");
        if (!(settlement instanceof Map<?,?> row)) throw new IllegalStateException("Missing created carrier settlement");
        return result(row);
    }

    private CarrierInvoiceAudit.Report verifyMainLegReview(Scope scope,UUID id,Review input,UUID carrier,Map<String,String> fields) {
        Detail saved = detail(scope,Kind.CARRIER_INVOICE,id);
        if (!input.relatedId().equals(saved.record().relatedId()) || !fields.equals(saved.reviewedFields())
                || saved.carrierAudit() == null || !"MAIN_LEG".equals(saved.carrierAudit().source())) {
            throw auditConflict("CARRIER_AUDIT_SAVE_REQUIRED","Save the main-leg invoice audit before creating a settlement draft.");
        }
        mainLegSettlements.lock(scope.tenant(),scope.branch(),input.relatedId());
        var current = carrierAudits.inspect(scope,input.relatedId(),carrier,fields,false);
        if (!"MAIN_LEG".equals(current.source()) || !"MATCHED".equals(current.status())) {
            throw auditConflict("CARRIER_AUDIT_MATCH_REQUIRED","Resolve the main-leg invoice audit findings before creating a settlement draft.");
        }
        if (!current.fingerprint().equals(input.auditFingerprint())
                || !current.fingerprint().equals(saved.carrierAudit().fingerprint())) {
            throw auditConflict("CARRIER_AUDIT_STALE","Main-leg audit findings changed. Run and save the audit again.");
        }
        return current;
    }

    private Result mainLegInvoice(Scope scope,UUID intake,UUID order,UUID carrier,CarrierInvoiceAudit.Report audit,
            Map<String,String> fields) {
        var created = mainLegSettlements.create(scope.tenant(),scope.branch(),scope.actor(),order,intake,carrier,
            audit.serviceDate(),audit.currency(),number(fields,"netAmount",2,10,true),required(fields,"reference",120));
        return new Result(created.id(),created.reference());
    }

    private static void checkAuditAcknowledgement(Review input,CarrierInvoiceAudit.Report audit) {
        if (input.auditFingerprint() != null && !audit.fingerprint().equals(input.auditFingerprint())) {
            throw auditConflict("CARRIER_AUDIT_STALE","Invoice audit findings changed. Run the audit again.");
        }
        if ("REVIEW_REQUIRED".equals(audit.status()) && (!Boolean.TRUE.equals(input.auditAcknowledged()) || input.auditFingerprint() == null)) {
            throw auditConflict("CARRIER_AUDIT_ACK_REQUIRED","Review and acknowledge the current invoice audit findings before creating a draft.");
        }
    }

    private static ResponseStatusException auditConflict(String code,String message) {
        var failure = new ResponseStatusException(HttpStatus.CONFLICT,message);
        failure.getBody().setProperty("code",code);
        return failure;
    }

    private void invoiceTripReference(Scope scope,UUID trip,Map<String,String> fields) {
        if (trip == null || carrierAudits.isMainLeg(scope,trip)) return;
        String booking = optional(fields,"bookingReference");
        if (booking != null && carrierAudits.hasMainLegBooking(scope,booking)) {
            throw bad("Select the matching rail or water booking for this invoice.");
        }
        String reference = db.query("""
            SELECT reference FROM transport_trips
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:trip AND status IN ('DELIVERED','CLOSED')
            """,params(scope,Kind.CARRIER_INVOICE).addValue("trip",trip),(row,n) -> row.getString("reference"))
            .stream().findFirst().orElseThrow(() -> bad("Choose a delivered or closed trip in this branch."));
        if (optional(fields,"tripReference") == null) fields.put("tripReference",reference);
    }

    private UUID carrierMapping(Scope scope,Map<String,String> fields,boolean approving) {
        String value = optional(fields,"carrierId");
        if (value == null) {
            fields.remove("carrierId");
            return null;
        }
        UUID id;
        try {
            id = UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw bad("Choose a valid carrier in this branch.");
        }
        if (!id.toString().equalsIgnoreCase(value)) throw bad("Choose a valid carrier in this branch.");
        var carrier = db.query("""
            SELECT name,status FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch AND id=:carrier
                AND status IN ('ACTIVE','ONBOARDING') FOR SHARE
            """,params(scope,Kind.CARRIER_INVOICE).addValue("carrier",id),(row,n) ->
                new CarrierMapping(row.getString("name"),row.getString("status")))
            .stream().findFirst().orElseThrow(() -> bad("Choose a carrier in this branch that is active or in onboarding."));
        if (approving && !"ACTIVE".equals(carrier.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Complete carrier onboarding before approving this invoice.");
        }
        fields.put("carrierId",id.toString());
        fields.put("carrier",carrier.name());
        return id;
    }

    private record CarrierMapping(String name,String status) { }

    private static Result result(Map<?,?> row) {
        return new Result((UUID) row.get("id"),(String) row.get("reference"));
    }

    private Entry lock(Scope scope,Kind kind,UUID id) {
        return db.query("SELECT "+SUMMARY+" FROM document_intake WHERE "+SCOPE+" AND id=:id FOR UPDATE",
            params(scope,kind).addValue("id",id),(row,n) -> entry(row)).stream().findFirst().orElseThrow(DocumentIntakeService::missing);
    }

    private static void requireReview(Entry row,int version) {
        if (!"REVIEW".equals(row.status()) || version != row.version()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This document changed. Reopen it before continuing.");
        }
    }

    void requireOpenReview(Scope scope,Kind kind,UUID id,int version) {
        requireReview(lock(scope,kind,id),version);
    }

    private static Map<String,String> reviewValues(Kind kind,Map<String,String> received) {
        Map<String,String> cleaned = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(keys(kind));
        switch (kind) {
            case ORDER -> keys.addAll(List.of("pickupLocationId","deliveryLocationId"));
            case DELIVERY_NOTE -> keys.add("deliveryLocationId");
            case CARRIER_INVOICE -> keys.addAll(List.of("carrierId","accessorials"));
        }
        if (received == null || received.size() > keys.size() || !keys.containsAll(received.keySet())) throw bad("Review fields do not match this document type.");
        for (String key : keys) {
            String value = received.get(key);
            if (value == null) continue;
            value = value.strip();
            int limit = switch (key) {
                case "instructions" -> 2000;
                case "accessorials" -> 4000;
                default -> 500;
            };
            if (value.length() > limit) throw bad("A reviewed field is too long.");
            cleaned.put(key,value);
        }
        if (kind == Kind.CARRIER_INVOICE) CarrierInvoiceAudit.normalizeAccessorials(cleaned);
        return cleaned;
    }

    private static String required(Map<String,String> fields,String key,int max) {
        String value = optional(fields,key);
        if (value == null || value.length() > max) throw bad("Review the required value for " + key + ".");
        return value;
    }

    private static String optional(Map<String,String> fields,String name) {
        String value = fields.get(name);
        return value == null || value.isBlank() ? null : value;
    }

    private static LocalDateTime dateTime(Map<String,String> fields,String key,boolean required) {
        String value = optional(fields,key);
        if (value == null && !required) return null;
        try {
            String local = value == null ? "" : digits(value).replace(' ','T');
            LocalDateTime parsed = LocalDateTime.parse(local);
            if (parsed.getYear() < 1 || parsed.getYear() > 9999) throw bad("Review the date and time for "+key+".");
            return parsed;
        } catch (DateTimeParseException error) {
            throw bad("Enter " + key + " as a local date and time in YYYY-MM-DD HH:mm format.");
        }
    }

    private static BigDecimal number(Map<String,String> fields,String key,int decimals,int integer,boolean positive) {
        String value = digits(required(fields,key,40));
        if (!value.matches("\\d+(\\.\\d+)?")) throw bad("Review the amount for "+key+" without a currency sign or separators.");
        BigDecimal result = new BigDecimal(value);
        if (result.scale() > decimals || result.precision()-result.scale() > integer || (positive && result.signum() == 0)) {
            throw bad("Review the amount or precision for "+key+".");
        }
        return result;
    }

    private Existing findDuplicate(MapSqlParameterSource parameters) {
        return db.query("""
            SELECT id,kind FROM document_intake
            WHERE tenant_id=:tenant AND branch_id=:branch AND checksum=:checksum
                AND (kind=:kind OR status<>'REJECTED')
            ORDER BY (status<>'REJECTED') DESC LIMIT 1
            """,parameters,(row,n) -> new Existing(row.getObject(1,UUID.class),Kind.valueOf(row.getString(2))))
            .stream().findFirst().orElse(null);
    }

    private UploadResult duplicate(Scope scope,Kind kind,Existing previous) {
        if (previous == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"The file's review changed during upload. Try again.");
        }
        if (previous.kind() != kind) {
            var conflict = new ResponseStatusException(HttpStatus.CONFLICT,"This file already has a review or approved record in another queue.");
            conflict.getBody().setProperty("code","INTAKE_FILE_IN_OTHER_QUEUE");
            throw conflict;
        }
        return new UploadResult(true,detail(scope,kind,previous.id()));
    }

    private void audit(Scope scope,Kind kind,UUID id,String action,List<String> fields) {
        db.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES(:tenant,:actor,:event,'document_intake',:id,
                jsonb_build_object('branchId',cast(:branch AS uuid),'kind',cast(:kind AS text),'fields',cast(:fields AS jsonb)))
            """,params(scope,kind).addValue("event","digital.intake."+action)
                .addValue("id",id.toString()).addValue("fields",JSON.writeValueAsString(fields)));
    }

    private void recordReview(Scope scope,Kind kind,UUID intakeId,int version,String action,
            Map<String,String> fields,UUID relatedId,String reason) {
        db.update("""
            INSERT INTO document_intake_reviews(tenant_id,branch_id,intake_id,version,action,fields,related_id,reason,actor_id)
            VALUES(:tenant,:branch,:id,:version,:action,cast(:fields AS jsonb),:related,:reason,:actor)
            """,params(scope,kind).addValue("id",intakeId).addValue("version",version).addValue("action",action)
            .addValue("fields",JSON.writeValueAsString(fields)).addValue("related",relatedId).addValue("reason",reason));
    }

    private static Entry entry(ResultSet row) throws SQLException {
        return new Entry(row.getObject("id",UUID.class),Kind.valueOf(row.getString("kind")),row.getString("status"),
            row.getInt("version"),row.getString("filename"),row.getString("media_type"),row.getInt("page_count"),
            row.getObject("related_id",UUID.class),row.getObject("result_id",UUID.class),row.getString("result_reference"),
            row.getString("rejection_reason"),row.getObject("created_at",OffsetDateTime.class),row.getObject("updated_at",OffsetDateTime.class));
    }

    private static MapSqlParameterSource params(Scope scope,Kind kind) {
        return new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch()).addValue("actor",scope.actor())
            .addValue("kind",kind == null ? null : kind.name());
    }

    private static byte[] checksum(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static ResponseStatusException bad(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,detail);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND,"Intake document was not found in this branch.");
    }

    record Review(int version,UUID relatedId,@NotNull @Size(max=24) Map<String,String> fields,
                  Boolean auditAcknowledged,@Size(max=64) String auditFingerprint) {}
    record Reject(int version,@NotNull @Size(max=500) String reason) {}
    record ExtractAgain(@NotNull @Min(1) Integer version) {}
    record Detail(Entry record,Extraction extraction,Map<String,String> reviewedFields,CarrierInvoiceAudit.Report carrierAudit) {}
    record UploadResult(boolean duplicate,Detail document) {}
    record ReviewVersion(int version,String action,Map<String,String> fields,UUID relatedId,String reason,String actor,OffsetDateTime at) {}
    record Link(UUID id,String key,String description,String legMode) {
        Link(UUID id,String key,String description) { this(id,key,description,null); }
    }
    record Entry(UUID id,Kind kind,String status,int version,String filename,String mediaType,int pageCount,UUID relatedId,
                 UUID resultId,String resultReference,String rejectionReason,OffsetDateTime createdAt,OffsetDateTime updatedAt) {}
    private record Existing(UUID id,Kind kind) {}
    private record Result(UUID id,String reference) {}
}
