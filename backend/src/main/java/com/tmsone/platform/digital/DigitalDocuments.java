package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalFiles.FileData;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class DigitalDocuments {
    private static final String MANAGED = """
        SELECT d.id,'REGISTER' AS source,d.title,d.kind,d.link_type,d.link_id,d.audience,d.status,d.expires_on,
            d.current_revision AS revision,r.filename AS filename,r.content_type,d.updated_at AS changed_at
        FROM digital_documents d JOIN digital_document_revisions r
            ON (r.tenant_id,r.branch_id,r.document_id,r.revision)=(d.tenant_id,d.branch_id,d.id,d.current_revision)
        WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND (
            :staff OR (d.status='ACTIVE' AND d.audience=:kind AND CASE d.link_type
              WHEN 'CUSTOMER' THEN d.link_id=:subject
              WHEN 'ORDER' THEN EXISTS(SELECT 1 FROM transport_orders o
                  WHERE (o.tenant_id,o.branch_id,o.id)=(d.tenant_id,d.branch_id,d.link_id) AND o.customer_id=:subject)
              WHEN 'DRIVER' THEN d.link_id=:subject
              WHEN 'CARRIER' THEN d.link_id=:subject
              WHEN 'TRIP' THEN CASE WHEN d.audience='DRIVER' THEN EXISTS(SELECT 1 FROM transport_trips t
                  WHERE (t.tenant_id,t.branch_id,t.id)=(d.tenant_id,d.branch_id,d.link_id)
                    AND :subject IN (t.driver_id,t.helper_id) AND t.status NOT IN ('DRAFT','PLANNED','CANCELLED'))
                  ELSE d.carrier_recipient_id=:subject AND EXISTS(SELECT 1 FROM digital_carrier_awards a
                      WHERE (a.tenant_id,a.branch_id,a.trip_id,a.carrier_id)=(d.tenant_id,d.branch_id,d.link_id,:subject)
                        AND a.status='AWARDED') END
              ELSE false END)
        )
        """;
    private static final String SOURCES = MANAGED + """
        UNION ALL
        SELECT d.id,'TRIP_FILE',d.file_name,d.kind,'TRIP',d.trip_id,'INTERNAL','ACTIVE',NULL,1,d.file_name,d.content_type,d.created_at
        FROM transport_documents d JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(d.tenant_id,d.branch_id,d.trip_id)
        WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND (:transport OR (:kind='DRIVER' AND
               :subject IN (t.driver_id,t.helper_id) AND t.status NOT IN ('DRAFT','PLANNED','CANCELLED')
               AND d.kind IN ('TRIP_SHEET','DRIVER_INSTRUCTIONS','LOAD_DOCUMENT','GATE_PASS')))
        UNION ALL
        SELECT p.id,'POD',o.reference,'DELIVERY_PROOF','ORDER',p.order_id,'CUSTOMER','ACTIVE',NULL,1,p.file_name,p.content_type,p.created_at
        FROM transport_pods p JOIN transport_orders o ON (o.tenant_id,o.branch_id,o.id)=(p.tenant_id,p.branch_id,p.order_id)
        WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND p.file_bytes IS NOT NULL
              AND (:transport OR (:kind='CUSTOMER' AND o.customer_id=:subject))
        UNION ALL
        SELECT f.id,'COMPLIANCE',c.requirement,'COMPLIANCE','COMPLIANCE',c.id,'INTERNAL','ACTIVE',c.due_date,1,
            f.file_name,f.content_type,f.created_at
        FROM fleet_compliance_evidence f JOIN fleet_compliance_records c
               ON (c.tenant_id,c.branch_id,c.id)=(f.tenant_id,f.branch_id,f.compliance_id)
        WHERE f.tenant_id=:tenant AND f.branch_id=:branch AND :fleet
        UNION ALL
        SELECT i.id,'INVOICE',i.reference,i.document_type,'INVOICE',i.id,'CUSTOMER','ACTIVE',NULL,1,
            i.reference || '.html','text/html',i.issued_at
        FROM commercial_invoices i WHERE i.tenant_id=:tenant AND i.branch_id=:branch AND i.status='ISSUED'
              AND (:finance OR (:kind='CUSTOMER' AND i.customer_id=:subject))
        """;
    private final NamedParameterJdbcTemplate db;
    private final DigitalEvents events;

    DigitalDocuments(NamedParameterJdbcTemplate db, DigitalEvents events) {
        this.db = db;
        this.events = events;
    }

    List<Entry> register(Visibility caller, String text, boolean archived) {
        var params = parameters(caller).addValue("archived",archived && caller.scope().internal())
            .addValue("search",text == null ? "" : text.strip());
        return db.query("SELECT * FROM (" + SOURCES + """
            ) documents WHERE (:archived OR status='ACTIVE') AND
              (:search='' OR strpos(lower(concat_ws(' ',title,filename,kind,source)),lower(:search))>0)
              ORDER BY changed_at DESC NULLS LAST,id LIMIT 300
            """,params,DigitalDocuments::entry);
    }

    List<Entry> searchWorkspace(Visibility caller, String term, int limit) {
        var params = parameters(caller).addValue("term",term).addValue("limit",limit);
        return db.query("SELECT * FROM (" + SOURCES + """
            ) documents WHERE status='ACTIVE'
              AND (NOT :staff OR source<>'INVOICE')
              AND (NOT :staff OR :finance OR (link_type<>'INVOICE' AND kind<>'BILLING'))
              AND (strpos(lower(title),:term)>0 OR strpos(lower(filename),:term)>0)
              ORDER BY CASE WHEN lower(title)=:term THEN 0
                            WHEN strpos(lower(title),:term)=1 THEN 1
                            WHEN strpos(lower(title),:term)>0 THEN 2 ELSE 3 END,
                       changed_at DESC NULLS LAST,id LIMIT :limit
            """,params,DigitalDocuments::entry);
    }

    Entry find(Visibility caller, Source source, UUID id) {
        return db.query("SELECT * FROM (" + SOURCES + ") documents WHERE source=:source AND id=:id",
            parameters(caller).addValue("source",source.name()).addValue("id",id),DigitalDocuments::entry)
            .stream().findFirst().orElseThrow(DigitalDocuments::missing);
    }

    List<Revision> revisions(Visibility caller, UUID id) {
        var entry = find(caller,Source.REGISTER,id);
        return db.query("""
            SELECT revision,filename,content_type,change_note,created_at
            FROM digital_document_revisions WHERE tenant_id=:tenant AND branch_id=:branch AND document_id=:id
                AND (:staff OR revision=:current) ORDER BY revision DESC
            """,parameters(caller).addValue("id",id).addValue("current",entry.revision()),(rs,n) ->
            new Revision(rs.getInt(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getObject(5,OffsetDateTime.class)));
    }

    List<Link> links(Scope scope, LinkType type, String text) {
        if (type == LinkType.GENERAL) return List.of();
        return db.query("SELECT id,label FROM (" + type.query + """
            ) candidates WHERE strpos(lower(label),lower(:search))>0 ORDER BY label LIMIT 100
            """,scope(scope).addValue("search",text == null ? "" : text.strip()),(rs,n) ->
            new Link(rs.getObject(1,UUID.class),rs.getString(2)));
    }

    @Transactional
    public UUID create(Scope scope, Upload input, FileData file) {
        LinkType type = input.linkType();
        if (type == LinkType.GENERAL ? input.linkId() != null : input.linkId() == null || !exists(scope,type,input.linkId())) {
            throw bad("Choose a related record in this branch");
        }
        String audience = input.audience();
        if (!validAudience(type,audience)) throw bad("The selected sharing audience does not match the related record");
        UUID carrier = null;
        if (type == LinkType.TRIP && "CARRIER".equals(audience)) {
            carrier = db.query("""
                SELECT carrier_id FROM digital_carrier_awards
                WHERE tenant_id=:tenant AND branch_id=:branch AND trip_id=:link AND status='AWARDED'
                """,scope(scope).addValue("link",input.linkId()),(rs,n) -> rs.getObject(1,UUID.class))
                .stream().findFirst().orElseThrow(() -> bad("Award the trip to a carrier before sharing this document"));
        }
        UUID id = db.queryForObject("""
            INSERT INTO digital_documents(tenant_id,branch_id,title,kind,link_type,link_id,audience,carrier_recipient_id,expires_on,notes,created_by)
            VALUES (:tenant,:branch,:title,:kind,:linkType,:link,:audience,:carrier,:expires,:notes,:actor) RETURNING id
            """,scope(scope).addValue("title",input.title().strip()).addValue("kind",input.kind())
            .addValue("linkType",type.name()).addValue("link",input.linkId()).addValue("audience",audience)
            .addValue("carrier",carrier).addValue("expires",input.expiresOn()).addValue("notes",clean(input.notes())),UUID.class);
        insertRevision(scope,id,1,file,null);
        events.record(scope,"digital.document.created","digital_document",id);
        return id;
    }

    @Transactional
    public UUID revise(Scope scope, UUID id, FileData file, String note) {
        var rows = db.query("""
            SELECT d.current_revision,r.checksum FROM digital_documents d JOIN digital_document_revisions r
            ON (r.tenant_id,r.branch_id,r.document_id,r.revision)=(d.tenant_id,d.branch_id,d.id,d.current_revision)
            WHERE d.tenant_id=:tenant AND d.branch_id=:branch AND d.id=:id AND d.status='ACTIVE' FOR UPDATE OF d
            """,scope(scope).addValue("id",id),(rs,n) -> new CurrentRevision(rs.getInt(1),rs.getBytes(2)));
        if (rows.isEmpty()) throw missing();
        CurrentRevision current = rows.getFirst();
        if (MessageDigest.isEqual(current.checksum(),checksum(file.bytes()))) throw bad("This file is already the current revision");
        int revision = current.number()+1;
        insertRevision(scope,id,revision,file,note);
        db.update("""
            UPDATE digital_documents SET current_revision=:revision,updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """,scope(scope).addValue("id",id).addValue("revision",revision));
        events.record(scope,"digital.document.revised","digital_document",id);
        return id;
    }

    @Transactional
    public UUID status(Scope scope, UUID id, String status) {
        var params = scope(scope).addValue("id",id).addValue("status",status);
        int updated = db.update("""
            UPDATE digital_documents SET status=:status,updated_at=now()
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND status<>:status
            """,params);
        if (updated == 0 && !Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM digital_documents WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id)
            """,params,Boolean.class))) throw missing();
        if (updated != 0) events.record(scope,"ARCHIVED".equals(status) ? "digital.document.archived" : "digital.document.restored","digital_document",id);
        return id;
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public FileData download(Visibility caller, Source source, UUID id, Integer revision) {
        Entry entry = find(caller,source,id);
        int requested = revision == null ? entry.revision() : revision;
        if (source != Source.REGISTER && requested != 1 || !caller.scope().internal() && requested != entry.revision()) throw missing();
        String sql = switch (source) {
            case REGISTER -> "SELECT filename,content_type,payload FROM digital_document_revisions WHERE tenant_id=:tenant AND branch_id=:branch AND document_id=:id AND revision=:revision";
            case TRIP_FILE -> "SELECT file_name,content_type,file_bytes FROM transport_documents WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id";
            case POD -> "SELECT file_name,content_type,file_bytes FROM transport_pods WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND file_bytes IS NOT NULL";
            case COMPLIANCE -> "SELECT file_name,content_type,payload FROM fleet_compliance_evidence WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id";
            case INVOICE -> throw bad("Open the issued invoice for printing");
        };
        return db.query(sql,parameters(caller).addValue("id",id).addValue("revision",requested),
            (rs,n) -> new FileData(rs.getString(1),rs.getString(2),rs.getBytes(3)))
            .stream().findFirst().orElseThrow(DigitalDocuments::missing);
    }

    private void insertRevision(Scope scope, UUID id, int revision, FileData file, String note) {
        db.update("""
            INSERT INTO digital_document_revisions(tenant_id,branch_id,document_id,revision,filename,content_type,payload,checksum,change_note,uploaded_by)
            VALUES(:tenant,:branch,:id,:revision,:filename,:media,:payload,:checksum,:note,:actor)
            """,scope(scope).addValue("id",id).addValue("revision",revision).addValue("filename",file.filename())
            .addValue("media",file.contentType()).addValue("payload",file.bytes()).addValue("checksum",checksum(file.bytes())).addValue("note",clean(note)));
    }

    private boolean exists(Scope scope, LinkType type, UUID id) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM ("+type.query+") candidates WHERE id=:id)",
            scope(scope).addValue("id",id),Boolean.class));
    }

    private static boolean validAudience(LinkType type,String audience) {
        return switch (audience) {
            case "INTERNAL" -> true;
            case "CUSTOMER" -> type == LinkType.CUSTOMER || type == LinkType.ORDER;
            case "CARRIER" -> type == LinkType.CARRIER || type == LinkType.TRIP;
            case "DRIVER" -> type == LinkType.DRIVER || type == LinkType.TRIP;
            default -> false;
        };
    }

    private static byte[] checksum(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }

    private static MapSqlParameterSource scope(Scope scope) {
        return new MapSqlParameterSource("tenant",scope.tenant()).addValue("branch",scope.branch()).addValue("actor",scope.actor());
    }

    private static MapSqlParameterSource parameters(Visibility caller) {
        return scope(caller.scope()).addValue("staff",caller.scope().internal()).addValue("kind",caller.scope().kind())
            .addValue("subject",caller.scope().subjectId(),java.sql.Types.OTHER).addValue("transport",caller.transport())
            .addValue("fleet",caller.fleet()).addValue("finance",caller.finance());
    }

    private static Entry entry(ResultSet rs,int n) throws SQLException {
        return new Entry(rs.getObject("id",UUID.class),Source.valueOf(rs.getString("source")),rs.getString("title"),
            rs.getString("kind"),rs.getString("link_type"),rs.getObject("link_id",UUID.class),rs.getString("audience"),
            rs.getString("status"),rs.getObject("expires_on",LocalDate.class),rs.getInt("revision"),rs.getString("filename"),
            rs.getString("content_type"),rs.getObject("changed_at",OffsetDateTime.class));
    }

    private static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"Document was not found in this workspace"); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    enum Source { REGISTER, TRIP_FILE, POD, COMPLIANCE, INVOICE }
    enum LinkType {
        GENERAL(""),
        TRIP("SELECT id,reference AS label FROM transport_trips WHERE tenant_id=:tenant AND branch_id=:branch"),
        ORDER("SELECT id,reference || ' · ' || pickup_location || ' → ' || delivery_location AS label FROM transport_orders WHERE tenant_id=:tenant AND branch_id=:branch"),
        CUSTOMER("SELECT id,code || ' · ' || name AS label FROM transport_customers WHERE tenant_id=:tenant AND branch_id=:branch"),
        CARRIER("SELECT id,code || ' · ' || name AS label FROM digital_carriers WHERE tenant_id=:tenant AND branch_id=:branch"),
        VEHICLE("SELECT id,code || ' · ' || name AS label FROM transport_resources WHERE tenant_id=:tenant AND branch_id=:branch AND kind IN ('VEHICLE','TRAILER')"),
        DRIVER("SELECT id,code || ' · ' || name AS label FROM transport_resources WHERE tenant_id=:tenant AND branch_id=:branch AND kind='DRIVER'"),
        INVOICE("SELECT id,reference || ' · ' || customer_name AS label FROM commercial_invoices WHERE tenant_id=:tenant AND branch_id=:branch");
        private final String query;
        LinkType(String query) { this.query=query; }
    }
    record Visibility(Scope scope,boolean transport,boolean fleet,boolean finance) {
        static Visibility forPermissions(Scope scope,List<String> permissions) {
            var keys = scope.internal() ? permissions : List.<String>of();
            return new Visibility(scope,keys.contains("transport.view"),keys.contains("fleet.view"),keys.contains("finance.view"));
        }
    }
    record Link(UUID id,String label) { }
    record Entry(UUID id,Source source,String title,String kind,String linkType,UUID linkId,String audience,String status,
                 LocalDate expiresOn,int revision,String filename,String contentType,OffsetDateTime changedAt) { }
    record Revision(int revision,String filename,String contentType,String note,OffsetDateTime createdAt) { }
    record CurrentRevision(int number,byte[] checksum) { }
    record Upload(@NotBlank @Size(max=180) String title,
                  @NotBlank @Pattern(regexp="CONTRACT|PERMIT|INSURANCE|TRIP_SHEET|INSTRUCTIONS|DELIVERY_PROOF|BILLING|OTHER") String kind,
                  @jakarta.validation.constraints.NotNull LinkType linkType,UUID linkId,
                  @NotBlank @Pattern(regexp="INTERNAL|CUSTOMER|CARRIER|DRIVER") String audience,
                  @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate expiresOn,
                  @Size(max=2000) String notes) { }
}
