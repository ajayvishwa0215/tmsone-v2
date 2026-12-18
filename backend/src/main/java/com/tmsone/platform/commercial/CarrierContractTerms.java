package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialRateStore.conflict;
import static com.tmsone.platform.commercial.CommercialRateStore.invalid;
import static com.tmsone.platform.commercial.CommercialRateStore.missing;
import static com.tmsone.platform.commercial.CommercialRateStore.uuid;

import com.tmsone.platform.commercial.CommercialRateStore.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class CarrierContractTerms {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<Charge>> CHARGES = new TypeReference<>() {};
    private static final String SELECT_TERMS = """
        SELECT r.*,c.code AS carrier_code,c.name AS carrier_name,
            coalesce(a.charges,'[]'::jsonb)::text AS accessorials
        FROM commercial_carrier_contract_terms r
        JOIN digital_carriers c ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.carrier_id)
        LEFT JOIN LATERAL (
            SELECT jsonb_agg(jsonb_build_object('code',x.code,'amount',x.amount) ORDER BY x.code) AS charges
            FROM commercial_carrier_contract_accessorials x
            WHERE (x.tenant_id,x.branch_id,x.terms_id)=(r.tenant_id,r.branch_id,r.id)
        ) a ON true
        WHERE r.tenant_id=? AND r.branch_id=?
        """;
    private static final RowMapper<Term> TERM_ROW = (row, index) -> new Term(
        uuid(row,"id"),row.getInt("version"),uuid(row,"carrier_id"),row.getString("carrier_code"),
        row.getString("carrier_name"),row.getString("reference"),row.getObject("effective_from",LocalDate.class),
        row.getObject("effective_to",LocalDate.class),row.getString("currency").strip(),row.getBigDecimal("base_amount"),
        row.getBigDecimal("fuel_percent"),JSON.readValue(row.getString("accessorials"),CHARGES));

    private final JdbcTemplate jdbc;
    private final CommercialRateStore rates;
    private final CommercialMasterCodes codes;

    CarrierContractTerms(JdbcTemplate jdbc,CommercialRateStore rates,CommercialMasterCodes codes) {
        this.jdbc=jdbc;
        this.rates=rates;
        this.codes=codes;
    }

    @Transactional(readOnly=true)
    public Workspace workspace(UUID tenant,UUID branch) {
        Scope scope=rates.scope(tenant,branch);
        var carriers=jdbc.query("""
            SELECT id,code,name FROM digital_carriers WHERE tenant_id=? AND branch_id=? AND status='ACTIVE'
            ORDER BY name,code
            """,(row,index) -> new Carrier(uuid(row,"id"),row.getString("code"),row.getString("name")),tenant,branch);
        return new Workspace(scope.currency(),decimals(scope),carriers,chargeCodes(scope),
            jdbc.query(SELECT_TERMS+" ORDER BY c.name,r.effective_from DESC,r.id",TERM_ROW,tenant,branch));
    }

    @Transactional(readOnly=true)
    public Term find(UUID tenant,UUID branch,UUID carrier,LocalDate serviceDate) {
        if (carrier==null || serviceDate==null) return null;
        return jdbc.query(SELECT_TERMS+"""
            AND r.carrier_id=? AND r.effective_from<=? AND (r.effective_to IS NULL OR r.effective_to>=?)
            """,TERM_ROW,tenant,branch,carrier,serviceDate,serviceDate).stream().findFirst().orElse(null);
    }

    @Transactional
    public Term create(UUID tenant,UUID branch,UUID actor,Input input) {
        Scope scope=rates.scope(tenant,branch);
        rates.lock(scope);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM digital_carriers WHERE tenant_id=? AND branch_id=? AND id=? AND status='ACTIVE')
            """,Boolean.class,tenant,branch,input.carrierId()))) throw invalid("Select an active carrier in this branch");
        List<Charge> accessorials=validate(scope,input,null);
        requireFreePeriod(scope,input,null);
        UUID id=jdbc.queryForObject("""
            INSERT INTO commercial_carrier_contract_terms(tenant_id,branch_id,carrier_id,reference,effective_from,
                effective_to,currency,base_amount,fuel_percent)
            VALUES (?,?,?,?,?,?,?,?,?) RETURNING id
            """,UUID.class,tenant,branch,input.carrierId(),CommercialBillingStore.clean(input.reference()),
            input.effectiveFrom(),input.effectiveTo(),scope.currency(),input.baseAmount(),input.fuelPercent());
        replaceCharges(scope,id,accessorials);
        Term saved=term(scope,id);
        audit(scope,actor,"commercial.carrier_contract_terms.created",null,saved);
        return saved;
    }

    @Transactional
    public Term update(UUID tenant,UUID branch,UUID actor,UUID id,Input input) {
        Scope scope=rates.scope(tenant,branch);
        rates.lock(scope);
        Term previous=term(scope,id);
        if (input.version()==null || previous.version()!=input.version()) {
            throw conflict("These carrier terms changed. Refresh before saving");
        }
        if (!previous.carrierId().equals(input.carrierId())) throw invalid("These terms belong to a different carrier");
        if (!previous.currency().equals(scope.currency())) throw conflict("These terms use a different branch currency");
        List<Charge> accessorials=validate(scope,input,previous);
        requireFreePeriod(scope,input,id);
        jdbc.update("""
            UPDATE commercial_carrier_contract_terms
            SET reference=?,effective_from=?,effective_to=?,base_amount=?,fuel_percent=?,version=version+1,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """,CommercialBillingStore.clean(input.reference()),input.effectiveFrom(),input.effectiveTo(),
            input.baseAmount(),input.fuelPercent(),tenant,branch,id);
        replaceCharges(scope,id,accessorials);
        Term saved=term(scope,id);
        audit(scope,actor,"commercial.carrier_contract_terms.updated",previous,saved);
        return saved;
    }

    private Term term(Scope scope,UUID id) {
        return jdbc.query(SELECT_TERMS+" AND r.id=?",TERM_ROW,scope.tenant(),scope.branch(),id).stream()
            .findFirst().orElseThrow(() -> missing("Carrier contract terms"));
    }

    private void requireFreePeriod(Scope scope,Input input,UUID except) {
        Boolean overlaps=jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM commercial_carrier_contract_terms
                WHERE tenant_id=? AND branch_id=? AND carrier_id=? AND (CAST(? AS uuid) IS NULL OR id<>?)
                AND (CAST(? AS date) IS NULL OR effective_from<=?)
                AND (effective_to IS NULL OR effective_to>=?))
            """,Boolean.class,scope.tenant(),scope.branch(),input.carrierId(),except,except,
            input.effectiveTo(),input.effectiveTo(),input.effectiveFrom());
        if (Boolean.TRUE.equals(overlaps)) throw conflict("Carrier contract terms already cover part of this period");
    }

    private List<Charge> validate(Scope scope,Input input,Term previous) {
        LocalDate start=input.effectiveFrom(),end=input.effectiveTo();
        if (start.getYear()<1 || start.getYear()>9999 || end!=null && (end.isBefore(start) || end.getYear()>9999)) {
            throw invalid("Enter a valid effective date range");
        }
        int scale=decimals(scope);
        requireScale(input.baseAmount(),scale);
        List<Charge> charges=input.accessorials()==null ? List.of() : input.accessorials();
        Set<String> selected=new HashSet<>();
        Set<String> activeCodes=new HashSet<>(chargeCodes(scope).stream().map(ChargeCode::code).toList());
        for (Charge charge:charges) {
            if (!selected.add(charge.code())) throw invalid("Enter each accessorial once");
            requireScale(charge.amount(),scale);
            if (!activeCodes.contains(charge.code()) && (previous==null || previous.accessorials().stream().noneMatch(
                    old -> old.code().equals(charge.code()) && old.amount().compareTo(charge.amount())==0))) {
                throw invalid("Select an active purchase accessorial in this branch");
            }
        }
        return charges;
    }

    private List<ChargeCode> chargeCodes(Scope scope) {
        return codes.mappingCharges(scope.tenant(),scope.branch(),false).stream()
            .filter(code -> code.active() && !CommercialMasterCodes.SYSTEM_CHARGES.contains(code.code()))
            .map(code -> new ChargeCode(code.code(),code.name(),code.nameAr())).toList();
    }

    private void replaceCharges(Scope scope,UUID id,List<Charge> charges) {
        jdbc.update("""
            DELETE FROM commercial_carrier_contract_accessorials WHERE tenant_id=? AND branch_id=? AND terms_id=?
            """,scope.tenant(),scope.branch(),id);
        if (charges.isEmpty()) return;
        jdbc.batchUpdate("""
            INSERT INTO commercial_carrier_contract_accessorials(tenant_id,branch_id,terms_id,code,amount)
            VALUES (?,?,?,?,?)
            """,charges.stream().map(charge -> new Object[]{scope.tenant(),scope.branch(),id,charge.code(),charge.amount()}).toList());
    }

    private void audit(Scope scope,UUID actor,String event,Term before,Term after) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,'commercial_carrier_contract_terms',?,
                jsonb_build_object('branchId',CAST(? AS uuid),'before',CAST(? AS jsonb),'after',CAST(? AS jsonb)))
            """,scope.tenant(),actor,event,after.id().toString(),scope.branch(),
            JSON.writeValueAsString(before),JSON.writeValueAsString(after));
    }

    private static int decimals(Scope scope) {
        return Math.min(scope.decimals(),2);
    }

    private static void requireScale(BigDecimal value,int decimals) {
        if (value.stripTrailingZeros().scale()>decimals) {
            throw invalid("Use the branch currency precision for contract amounts");
        }
    }

    public record Term(UUID id,int version,UUID carrierId,String carrierCode,String carrierName,String reference,
                       LocalDate effectiveFrom,LocalDate effectiveTo,String currency,BigDecimal baseAmount,
                       BigDecimal fuelPercent,List<Charge> accessorials) {}
    public record Charge(@NotBlank @Pattern(regexp=CommercialMasterCodes.CODE) String code,
                         @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=14,fraction=2) BigDecimal amount) {}
    public record Input(@NotNull UUID carrierId,@Size(max=120) String reference,@NotNull LocalDate effectiveFrom,
                        LocalDate effectiveTo,@NotNull @DecimalMin("0") @Digits(integer=14,fraction=2) BigDecimal baseAmount,
                        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=4) BigDecimal fuelPercent,
                        @Size(max=40) List<@NotNull @Valid Charge> accessorials,@Min(1) Integer version) {}
    public record Workspace(String currency,int decimals,List<Carrier> carriers,List<ChargeCode> chargeCodes,List<Term> terms) {}
    public record Carrier(UUID id,String code,String name) {}
    public record ChargeCode(String code,String labelEn,String labelAr) {}
}
