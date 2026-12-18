package com.tmsone.platform.intake;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalCarrierInputs.Profile;
import com.tmsone.platform.digital.DigitalCarrierProfiles;
import com.tmsone.platform.intake.DocumentIntakeFields.Kind;
import com.tmsone.platform.intake.DocumentIntakeService.Link;
import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.transport.IntakeOrderDraft;
import com.tmsone.platform.transport.TransportInputs.CustomerInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
class DocumentIntakeMasters {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CODE = "[A-Za-z0-9][A-Za-z0-9_.-]{0,39}";
    private final JdbcTemplate jdbc;
    private final MasterCatalog catalog;
    private final DocumentIntakeService intake;
    private final IntakeOrderDraft orders;
    private final DigitalCarrierProfiles carrierProfiles;

    DocumentIntakeMasters(JdbcTemplate jdbc, MasterCatalog catalog, DocumentIntakeService intake, IntakeOrderDraft orders,
                          DigitalCarrierProfiles carrierProfiles) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.intake = intake;
        this.orders = orders;
        this.carrierProfiles = carrierProfiles;
    }

    @Transactional
    public Map<String,Object> createCarrier(Scope scope,Kind kind,UUID id,CarrierSubmission input) {
        if (kind != Kind.CARRIER_INVOICE) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"This intake type has no carrier master to create");
        }
        intake.requireOpenReview(scope,kind,id,input.version());
        var created = carrierProfiles.register(scope,input.carrier());
        result(scope,kind,id,"CARRIER",(UUID)created.get("id"),(String)created.get("code"),(String)created.get("name"),false);
        return created;
    }

    Workspace workspace(Scope scope, Kind kind, UUID id, List<String> grants) {
        boolean editable = "REVIEW".equals(intake.detail(scope,kind,id).record().status()) && grants.contains("digital.update");
        boolean mapLocation = kind == Kind.ORDER || kind == Kind.DELIVERY_NOTE;
        List<Link> locations = !mapLocation ? List.of() : catalog.list(scope.tenant(),scope.branch(),"LOCATION").stream()
            .filter(MasterCatalog.Entry::active)
            .map(location -> new Link(location.id(),location.code(),location.name()))
            .toList();
        List<CarrierLink> carriers = kind != Kind.CARRIER_INVOICE ? List.of() : jdbc.query("""
            SELECT id,code,name,status FROM digital_carriers
            WHERE tenant_id=? AND branch_id=? AND status IN ('ACTIVE','ONBOARDING')
            ORDER BY name,code
            """,(rs,n) -> new CarrierLink(rs.getObject("id",UUID.class),rs.getString("code"),rs.getString("name"),
                rs.getString("status")),scope.tenant(),scope.branch());
        return new Workspace(editable && kind == Kind.ORDER && (grants.contains("transport.create") || grants.contains("settings.configure")),
            editable && mapLocation && grants.contains("settings.configure"),locations,
            editable && kind == Kind.CARRIER_INVOICE && grants.contains("digital.create"),carriers);
    }

    @Transactional
    public Result findOrCreateCustomer(Scope scope, Kind kind, UUID id, CustomerSubmission input) {
        if (kind != Kind.ORDER) throw unsupportedMaster();
        prepare(scope,kind,id,input.version());
        var customer = input.customer();
        String code = cleanCode(customer.code());
        String name = customer.name().strip();
        String taxId = clean(customer.trn());
        List<Candidate> matches = jdbc.query("""
            SELECT id,code,name,trn,active FROM transport_customers
            WHERE tenant_id=? AND branch_id=? AND (
                code=? OR trn=?
                OR regexp_replace(lower(btrim(name)), '[[:space:]]+', ' ', 'g')
                    = regexp_replace(lower(btrim(?)), '[[:space:]]+', ' ', 'g'))
            """,(rs,n) -> new Candidate(rs.getObject("id",UUID.class),rs.getString("code"),rs.getString("name"),
                rs.getString("trn"),rs.getBoolean("active")),scope.tenant(),scope.branch(),code,taxId,name);
        Candidate found = identify(matches,code,taxId,name,true);
        if (found != null) return result(scope,kind,id,"CUSTOMER",found.id(),found.code(),found.name(),true);
        var created = orders.createCustomer(scope.tenant(),scope.branch(),scope.actor(),
            new CustomerInput(code,name,customer.contact(),customer.email(),customer.phone(),customer.billingAddress(),
                taxId,customer.creditTermsDays(),customer.slaNotes(),customer.notificationPreference(),true));
        return result(scope,kind,id,"CUSTOMER",(UUID)created.get("id"),(String)created.get("code"),(String)created.get("name"),false);
    }

    @Transactional
    public Result findOrCreateLocation(Scope scope, Kind kind, UUID id, LocationSubmission submission) {
        if (kind != Kind.ORDER && kind != Kind.DELIVERY_NOTE) throw unsupportedMaster();
        prepare(scope,kind,id,submission.version());
        LocationInput input = submission.location();
        String code = cleanCode(input.code());
        String name = input.name().strip();
        String address = clean(input.address());
        List<Candidate> matches = jdbc.query("""
            SELECT id,code,name,details->>'address' AS address,active FROM master_data_records
            WHERE tenant_id=? AND branch_id=? AND kind='LOCATION' AND (
                code=? OR regexp_replace(lower(btrim(name)), '[[:space:]]+', ' ', 'g')
                    = regexp_replace(lower(btrim(?)), '[[:space:]]+', ' ', 'g'))
            """,(rs,n) -> new Candidate(rs.getObject("id",UUID.class),rs.getString("code"),rs.getString("name"),
                rs.getString("address"),rs.getBoolean("active")),scope.tenant(),scope.branch(),code,name);
        Candidate found = identify(matches,code,address,name,false);
        if (found != null) return result(scope,kind,id,"LOCATION",found.id(),found.code(),found.name(),true);
        ObjectNode details = JSON.createObjectNode();
        putIfPresent(details,"type",input.type());
        putIfPresent(details,"address",address);
        putIfPresent(details,"contactName",input.contactName());
        putIfPresent(details,"contactPhone",input.contactPhone());
        String newCode = code == null ? "LOC-" + UUID.randomUUID().toString().replace("-","").substring(0,12) : code;
        var created = catalog.save(scope.tenant(),scope.branch(),scope.actor(),null,
            new MasterCatalog.Input("LOCATION",newCode,name,null,true,null,details));
        return result(scope,kind,id,"LOCATION",created.id(),created.code(),created.name(),false);
    }

    private void prepare(Scope scope, Kind kind, UUID id, int version) {
        intake.requireOpenReview(scope,kind,id,version);
        // The standard master and customer writers use this same branch lock.
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",
            UUID.class,scope.tenant(),scope.branch());
    }

    private static Candidate identify(List<Candidate> matches, String code, String identity, String name, boolean taxId) {
        if (matches.isEmpty()) return null;
        var exact = matches.stream().filter(match -> match.code().equals(code)
            || taxId && identity != null && identity.equals(match.identity())).toList();
        List<Candidate> candidates = exact.isEmpty() ? matches : exact;
        if (candidates.size() != 1) throw conflict();
        Candidate candidate = candidates.getFirst();
        String previousIdentity = clean(candidate.identity());
        if (!candidate.active() || !normalize(candidate.name()).equals(normalize(name))
                || (previousIdentity != null && identity != null && !normalize(previousIdentity).equals(normalize(identity)))) {
            throw conflict();
        }
        return candidate;
    }

    private Result result(Scope scope, Kind kind, UUID intakeId, String masterKind, UUID id, String key, String name, boolean reused) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES(?,?,?,'document_intake',?,jsonb_build_object(
                'branchId',CAST(? AS uuid),'kind',CAST(? AS text),'masterKind',CAST(? AS text),'masterId',CAST(? AS uuid)))
            """,scope.tenant(),scope.actor(),reused ? "digital.intake.master_reused" : "digital.intake.master_created",
            intakeId.toString(),scope.branch(),kind.name(),masterKind,id);
        return new Result(id,key,name,reused);
    }

    private static ResponseStatusException unsupportedMaster() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND,"This intake type does not use that master record");
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String cleanCode(String value) {
        String code = clean(value);
        if (code == null) return null;
        if (!code.matches(CODE)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "Use up to 40 letters, numbers, dots, underscores or hyphens for the master code");
        return code.toUpperCase(Locale.ROOT);
    }

    private static String normalize(String value) {
        return value.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static void putIfPresent(ObjectNode fields, String field, String value) {
        String cleaned = clean(value);
        if (cleaned != null) fields.put(field,cleaned);
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
            "A similar or inactive master already exists. Check the branch master list before continuing.");
    }

    record Workspace(boolean canCreateCustomer, boolean canCreateLocation, List<Link> locations,
                     boolean canCreateCarrier, List<CarrierLink> carriers) {}
    record CarrierLink(UUID id, String key, String description, String status) {}
    record Result(UUID id, String key, String description, boolean reused) {}
    record CarrierSubmission(@NotNull @Min(1) Integer version, @NotNull @Valid Profile carrier) {}
    private record Candidate(UUID id, String code, String name, String identity, boolean active) {}
    record CustomerSubmission(@NotNull @Min(1) Integer version, @NotNull @Valid CustomerInput customer) {}
    record LocationSubmission(@NotNull @Min(1) Integer version, @NotNull @Valid LocationInput location) {}
    record LocationInput(@Size(max=40) String code, @NotBlank @Size(max=180) String name,
        @Size(max=500) String address, @Size(max=180) String contactName, @Size(max=40) String contactPhone,
        @Pattern(regexp="WAREHOUSE|HUB|PORT|BORDER|CUSTOMER_SITE|OTHER") String type) {}
}
