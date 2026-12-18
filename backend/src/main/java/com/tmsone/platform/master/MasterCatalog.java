package com.tmsone.platform.master;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class MasterCatalog {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SELECT = """
        SELECT id,kind,code,name,name_ar,active,version,details::text FROM master_data_records
        WHERE tenant_id=? AND branch_id=?
        """;
    private static final RowMapper<Entry> ENTRY = (rs,row) -> new Entry(rs.getObject("id",UUID.class),rs.getString("kind"),
        rs.getString("code"),rs.getString("name"),rs.getString("name_ar"),rs.getBoolean("active"),
        rs.getInt("version"),JSON.readTree(rs.getString("details")));
    private final JdbcTemplate jdbc;
    private final MasterDataValidation validation;

    public MasterCatalog(JdbcTemplate jdbc) {
        this.jdbc=jdbc;
        this.validation=new MasterDataValidation(this,jdbc);
    }

    public List<Entry> list(UUID tenant, UUID branch, String kind) {
        return kind == null ? jdbc.query(SELECT+" ORDER BY kind,name,code",ENTRY,tenant,branch)
            : jdbc.query(SELECT+" AND kind=? ORDER BY name,code",ENTRY,tenant,branch,kind);
    }

    public Optional<Entry> find(UUID tenant, UUID branch, UUID id, String kind) {
        return jdbc.query(SELECT+" AND id=? AND kind=?",ENTRY,tenant,branch,id,kind).stream().findFirst();
    }

    public Optional<Entry> findCode(UUID tenant, UUID branch, String kind, String code) {
        return jdbc.query(SELECT+" AND kind=? AND code=?",ENTRY,tenant,branch,kind,code).stream().findFirst();
    }

    public Entry requireActive(UUID tenant, UUID branch, UUID id, String kind) {
        return find(tenant,branch,id,kind).filter(Entry::active)
            .orElseThrow(()->invalid("Select an active "+kind.toLowerCase(Locale.ROOT).replace('_',' ')+" for this branch"));
    }

    JsonNode validateDetails(UUID tenant,UUID branch,String kind,JsonNode details,boolean active) {
        return validation.validate(tenant,branch,kind,details,active);
    }

    public TaxCategory taxCategory(UUID tenant,UUID branch,UUID id) {
        Entry category=requireActive(tenant,branch,id,"TAX_CATEGORY");
        return new TaxCategory(category.id(),category.code(),category.name(),category.nameAr(),
            MasterDataValidation.taxComponents(category.details()));
    }

    public Entry validateReason(UUID tenant, UUID branch, UUID id, String note, Set<String> contexts) {
        if (id==null) return null;
        Entry reason=requireActive(tenant,branch,id,"REASON_CODE");
        if (!contexts.contains(reason.details().path("context").asText("")))
            throw invalid("Select a reason for this action");
        if (reason.details().path("requiresNotes").asBoolean() && (note==null || note.isBlank()))
            throw invalid("Enter notes for the selected reason code");
        return reason;
    }

    @Transactional
    public Entry save(UUID tenant, UUID branch, UUID actor, UUID id, Input input) {
        String kind=kind(input.kind());
        String code=input.code().strip().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9_.-]{0,39}")) throw invalid("Use a code of up to 40 letters, numbers, dots, underscores or hyphens");
        jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",UUID.class,tenant,branch);
        boolean active=!Boolean.FALSE.equals(input.active());
        Entry current=null;
        if (id!=null) {
            current=find(tenant,branch,id,kind).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Master record not found"));
            if (!current.code().equals(code)) throw invalid("A master record code is permanent. Create a replacement code when needed");
            if (input.version()==null || current.version()!=input.version()) throw conflict("Reload the latest master record before saving");
            if (!active && current.active()) validation.ensureNoActiveDependents(tenant,branch,id);
        }
        JsonNode normalized=validateDetails(tenant,branch,kind,input.details(),active);
        if ("CHARGE_CODE".equals(kind) && current!=null && current.details().hasNonNull("taxCategoryId")
                && !normalized.hasNonNull("taxCategoryId")) {
            ((ObjectNode)normalized).remove("taxCategory");
        }
        String details=JSON.writeValueAsString(normalized);
        String nameAr=input.nameAr()==null || input.nameAr().isBlank()?null:input.nameAr().strip();
        boolean creating=id==null;
        try {
            if (creating) {
                id=jdbc.queryForObject("""
                    INSERT INTO master_data_records(tenant_id,branch_id,kind,code,name,name_ar,active,details,updated_by)
                    VALUES(?,?,?,?,?,?,?,cast(? AS jsonb),?) RETURNING id
                    """,UUID.class,tenant,branch,kind,code,input.name().strip(),nameAr,active,details,actor);
            } else {
                jdbc.update("""
                    UPDATE master_data_records SET name=?,name_ar=?,active=?,details=cast(? AS jsonb),
                      version=version+1,updated_at=now(),updated_by=?
                    WHERE tenant_id=? AND branch_id=? AND id=?
                    """,input.name().strip(),nameAr,active,details,actor,tenant,branch,id);
            }
        } catch (DuplicateKeyException duplicate) {
            throw conflict("This code or device identifier is already in use");
        }
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,'master_data_record',?,jsonb_build_object('branchId',cast(? AS uuid),
                'kind',cast(? AS text),'code',cast(? AS text),'active',cast(? AS boolean)))
            """,tenant,actor,creating?"master.created":"master.updated",id.toString(),branch,kind,code,active);
        return find(tenant,branch,id,kind).orElseThrow();
    }

    public static String kind(String value) {
        if (!MasterDataValidation.KINDS.contains(value)) throw invalid("Unknown master data kind");
        return value;
    }

    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }

    public record Entry(UUID id,String kind,String code,String name,String nameAr,boolean active,int version,JsonNode details) { }
    public record TaxCategory(UUID id,String code,String name,String nameAr,List<TaxComponent> components) { }
    public record TaxComponent(String code,String name,String nameAr,BigDecimal rate) { }
    public record Input(@NotBlank String kind,@NotBlank @Size(max=40) String code,@NotBlank @Size(max=180) String name,
                        @Size(max=180) String nameAr,Boolean active,Integer version,@NotNull JsonNode details) { }
}
