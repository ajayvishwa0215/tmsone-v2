package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialRateInputs.*;
import static com.tmsone.platform.commercial.CommercialRateStore.*;

import com.tmsone.platform.shared.ExcelImport;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class CommercialRatesService {
    private final JdbcTemplate jdbc;
    private final CommercialRateStore store;
    private final CommercialRatePricing pricing;
    private final Validator validator;
    private final CommercialMasterCodes codes;
    private final com.tmsone.platform.master.MasterCatalog masters;
    private final com.tmsone.platform.settings.OperatingSettings operating;

    CommercialRatesService(JdbcTemplate jdbc, CommercialRateStore store, CommercialRatePricing pricing, Validator validator,
            com.tmsone.platform.settings.OperatingSettings operating,CommercialMasterCodes codes,
            com.tmsone.platform.master.MasterCatalog masters) {
        this.jdbc = jdbc;
        this.store = store;
        this.pricing = pricing;
        this.validator = validator;
        this.operating = operating;
        this.codes = codes;
        this.masters = masters;
    }

    Workspace workspace(UUID tenant, UUID branch) {
        Scope scope = store.scope(tenant,branch);
        return new Workspace(scope.currency(),scope.today(),store.customers(scope),store.contracts(scope),
            store.list(scope),store.orderChoices(scope),operating.defaults(tenant,branch),codes.accessorials(tenant,branch),
            tariffPlaces(scope,"LANE"),tariffPlaces(scope,"ZONE"));
    }

    Detail detail(UUID tenant, UUID branch, UUID rateId) { return detail(store.scope(tenant,branch),rateId); }

    private Detail detail(Scope scope, UUID rateId) {
        Rate rate = store.rate(scope,rateId);
        return new Detail(rate,store.charges(scope,rateId),jdbc.queryForList("""
            SELECT a.occurred_at AS "occurredAt",a.event_key AS action,a.detail->>'reason' AS reason,u.display_name AS actor
            FROM audit_events a LEFT JOIN app_users u ON u.id=a.actor_user_id
            WHERE a.tenant_id=? AND a.entity_type='commercial_rate_version' AND a.entity_id=?
            ORDER BY a.occurred_at DESC,a.id DESC
            """, scope.tenant(),rateId.toString()));
    }

    @Transactional
    public Detail create(UUID tenant, UUID branch, UUID actor, Terms input) {
        Scope scope = store.scope(tenant,branch);
        store.lock(scope);
        validate(scope,input);
        UUID contract = input.contractId() != null ? contract(scope,input.contractId()) :
            createContract(scope,input.customerId(),input.contractCode(),input.contractName());
        return detail(scope,insert(scope,actor,contract,input));
    }

    @Transactional
    public Detail update(UUID tenant, UUID branch, UUID actor, UUID rateId, Terms input) {
        Scope scope = store.scope(tenant,branch);
        store.lock(scope);
        Rate existing = store.rate(scope,rateId);
        if (!"DRAFT".equals(existing.status())) throw conflict("Only draft rates may be edited. Open a new version to amend approved terms");
        if (input.contractId() != null && !existing.contractId().equals(input.contractId())) {
            throw invalid("A version cannot move to another contract");
        }
        validate(scope,input);
        Object[] columns = values(scope,input);
        Object[] params = java.util.Arrays.copyOf(columns,columns.length+3);
        params[columns.length]=scope.tenant();
        params[columns.length+1]=scope.branch();
        params[columns.length+2]=rateId;
        jdbc.update("""
            UPDATE commercial_rate_versions SET origin=?,destination=?,equipment=?,service_type=?,basis=?,currency=?,
                unit_rate=?,variable_km_rate=?,minimum_charge=?,fuel_surcharge_pct=?,effective_from=?,effective_to=?,
                notes=?,lane_id=?,origin_zone_id=?,destination_zone_id=?,minimum_tonnes=?,below_tonnes=?,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=?
            """, params);
        replaceCharges(scope,rateId,input.accessorials());
        store.audit(scope,actor,"commercial.rate.edited","commercial_rate_version",rateId,null);
        return detail(scope,rateId);
    }

    @Transactional
    public Detail action(UUID tenant, UUID branch, UUID actor, UUID rateId, Action input) {
        Scope scope = store.scope(tenant,branch);
        store.lock(scope);
        Rate rate = store.rate(scope,rateId);
        String next = switch (input.action()) {
            case "SUBMIT" -> transition(rate,"DRAFT","IN_REVIEW");
            case "WITHDRAW", "RETURN_TO_DRAFT" -> transition(rate,"IN_REVIEW","DRAFT");
            case "APPROVE" -> transition(rate,"IN_REVIEW","ACTIVE");
            case "SUSPEND" -> transition(rate,"ACTIVE","SUSPENDED");
            default -> throw invalid("Select a supported rate action");
        };
        String reason = clean(input.reason());
        if (Set.of("SUSPEND","RETURN_TO_DRAFT").contains(input.action()) && reason == null) {
            throw invalid("Enter a reason for this decision");
        }
        if ("ACTIVE".equals(next)) {
            if (!scope.currency().equals(rate.currency())) throw conflict("Rate currency no longer matches the tenant billing currency");
            boolean duplicate = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM commercial_rate_versions r JOIN commercial_contracts c
                    ON (c.tenant_id,c.branch_id,c.id)=(r.tenant_id,r.branch_id,r.contract_id)
                    WHERE r.tenant_id=? AND r.branch_id=? AND c.customer_id=? AND r.id<>? AND r.status='ACTIVE'
                      AND r.lane_id IS NOT DISTINCT FROM CAST(? AS uuid)
                      AND r.origin_zone_id IS NOT DISTINCT FROM CAST(? AS uuid)
                      AND r.destination_zone_id IS NOT DISTINCT FROM CAST(? AS uuid)
                      AND (r.lane_id IS NOT NULL OR r.origin_zone_id IS NOT NULL OR
                        (lower(r.origin)=lower(?) AND lower(r.destination)=lower(?)))
                      AND ((r.minimum_tonnes IS NULL AND r.below_tonnes IS NULL
                            AND CAST(? AS numeric) IS NULL AND CAST(? AS numeric) IS NULL)
                        OR ((r.minimum_tonnes IS NOT NULL OR r.below_tonnes IS NOT NULL)
                            AND (CAST(? AS numeric) IS NOT NULL OR CAST(? AS numeric) IS NOT NULL)
                            AND numrange(r.minimum_tonnes,r.below_tonnes,'[)') && numrange(CAST(? AS numeric),CAST(? AS numeric),'[)')))
                      AND r.equipment IS NOT DISTINCT FROM CAST(? AS varchar)
                      AND r.service_type IS NOT DISTINCT FROM CAST(? AS varchar) AND r.effective_from=?)
                """, Boolean.class,scope.tenant(),scope.branch(),rate.customerId(),rateId,
                    rate.laneId(),rate.originZoneId(),rate.destinationZoneId(),rate.origin(),rate.destination(),
                    rate.minimumTonnes(),rate.belowTonnes(),rate.minimumTonnes(),rate.belowTonnes(),rate.minimumTonnes(),rate.belowTonnes(),
                    rate.equipment(),rate.serviceType(),rate.effectiveFrom()));
            if (duplicate) throw conflict("Another approved rate has overlapping terms for this customer, route and start date");
        }
        jdbc.update("UPDATE commercial_rate_versions SET status=?,updated_at=now() WHERE tenant_id=? AND branch_id=? AND id=?",
            next,scope.tenant(),scope.branch(),rateId);
        store.audit(scope,actor,"commercial.rate."+input.action().toLowerCase(Locale.ROOT),"commercial_rate_version",rateId,reason);
        return detail(scope,rateId);
    }

    @Transactional
    public Imported importSheet(UUID tenant, UUID branch, UUID actor, UUID customerId, UUID contractId, String code,
                                String name, LocalDate effectiveFrom, MultipartFile file) {
        Scope scope = store.scope(tenant,branch);
        List<CommercialRateCsv.Line> lines = CommercialRateCsv.read(file,scope.currency(),effectiveFrom);
        store.lock(scope);
        UUID contract = contractId != null ? contract(scope,contractId) : createContract(scope,customerId,code,name);
        Set<ImportKey> seen = new HashSet<>();
        for (var line : lines) {
            Terms rate = line.terms();
            String problems = validator.validate(rate).stream()
                .map(violation -> violation.getPropertyPath()+" "+violation.getMessage()).sorted()
                .collect(java.util.stream.Collectors.joining(", "));
            if (!problems.isEmpty()) throw invalid("CSV row "+line.row()+": "+problems);
            validate(scope,rate);
            if (!seen.add(new ImportKey(rate.origin().strip().toLowerCase(Locale.ROOT),rate.destination().strip().toLowerCase(Locale.ROOT),
                    equipmentSelector(rate.equipment()),clean(rate.serviceType()),rate.effectiveFrom()))) {
                throw invalid("CSV row "+line.row()+" duplicates the same lane, selectors and effective date in this file");
            }
            insert(scope,actor,contract,rate);
        }
        store.audit(scope,actor,"commercial.contract.rate_sheet_imported","commercial_contract",contract,lines.size()+" draft rate(s)");
        return new Imported(contract,lines.size());
    }

    @Transactional
    public ExcelImport.Report importExcel(UUID tenant,UUID branch,UUID actor,CommercialRateExcel.Target target,
                                          MultipartFile file,boolean rtl,boolean commit) {
        List<ExcelImport.InputRow> rows;
        try {
            rows=CommercialRateExcel.read(file);
        } catch (ExcelImport.Problem failure) {
            return ExcelImport.Report.rejected(failure.code());
        }
        Scope scope=store.scope(tenant,branch);
        if (commit) store.lock(scope);
        LocalDate from=target.effectiveFrom();
        if (from==null || from.getYear()<1 || from.getYear()>9999) {
            throw invalid(copy(rtl,"Choose a default effective date.","اختر تاريخ السريان الافتراضي."));
        }
        String targetCode=rateImportCode(scope,target,rtl);
        List<CommercialRateExcel.Candidate> candidates=rows.stream()
            .map(row -> CommercialRateExcel.parse(row,scope.currency(),from,validator,rtl)).toList();
        for (var candidate : candidates) {
            if (candidate.hasError()) continue;
            try {
                validate(scope,candidate.terms());
            } catch (RateFieldError failure) {
                candidate.error(failure.field,failure.code,copy(rtl,failure.getReason(),failure.arabic));
            }
        }
        checkRateWindows(scope,target.contractId(),candidates,rtl);
        List<ExcelImport.Row> preview=candidates.stream().map(candidate -> candidate.preview(targetCode)).toList();
        if (!commit || candidates.stream().anyMatch(CommercialRateExcel.Candidate::hasError)) {
            return new ExcelImport.Report(null,preview,List.of());
        }
        UUID contract=target.contractId()==null
            ? createContract(scope,target.customerId(),targetCode,target.contractName())
            : target.contractId();
        List<ExcelImport.Created> created=new ArrayList<>();
        for (var candidate : candidates) {
            UUID id=insert(scope,actor,contract,candidate.terms());
            created.add(new ExcelImport.Created(id,targetCode+" · v"+store.rate(scope,id).versionNo()));
        }
        store.audit(scope,actor,"commercial.contract.rate_sheet_imported","commercial_contract",contract,created.size()+" Excel draft rate(s)");
        return new ExcelImport.Report(null,preview,created);
    }

    private String rateImportCode(Scope scope,CommercialRateExcel.Target target,boolean rtl) {
        List<Contract> contracts=store.contracts(scope);
        if (target.contractId()!=null) {
            return contracts.stream().filter(item -> item.id().equals(target.contractId())).map(Contract::code).findFirst()
                .orElseThrow(() -> invalid(copy(rtl,"Choose a contract for this branch.","اختر عقداً لهذا الفرع.")));
        }
        try {
            store.customer(scope,target.customerId());
        } catch (ResponseStatusException failure) {
            throw invalid(copy(rtl,"Choose a customer in this branch.","اختر عميلاً في هذا الفرع."));
        }
        String code=clean(target.contractCode());
        String name=clean(target.contractName());
        if (code==null || !code.toUpperCase(Locale.ROOT).matches(CommercialMasterCodes.CODE) || name==null || name.length()>180) {
            throw invalid(copy(rtl,"Enter a valid contract code and name.","أدخل رمز عقد صالحاً واسماً للعقد."));
        }
        String canonical=code.toUpperCase(Locale.ROOT);
        if (contracts.stream().anyMatch(item -> item.code().equalsIgnoreCase(canonical))) {
            throw conflict(copy(rtl,"This contract code already exists. Select the existing contract.",
                "رمز العقد موجود بالفعل. اختر العقد الحالي."));
        }
        return canonical;
    }

    private void checkRateWindows(Scope scope,UUID contract,List<CommercialRateExcel.Candidate> candidates,boolean rtl) {
        var existing=new HashMap<ImportLane,List<RateWindow>>();
        if (contract!=null) {
            jdbc.query("""
                SELECT origin,destination,equipment,service_type,effective_from,effective_to
                FROM commercial_rate_versions
                WHERE tenant_id=? AND branch_id=? AND contract_id=? AND lane_id IS NULL AND origin_zone_id IS NULL
                    AND destination_zone_id IS NULL AND minimum_tonnes IS NULL AND below_tonnes IS NULL
                """,rs -> {
                    var lane=importLane(rs.getString("origin"),rs.getString("destination"),rs.getString("equipment"),rs.getString("service_type"));
                    existing.computeIfAbsent(lane,unused -> new ArrayList<>()).add(
                        new RateWindow(rs.getObject("effective_from",LocalDate.class),rs.getObject("effective_to",LocalDate.class)));
                },scope.tenant(),scope.branch(),contract);
        }
        var batch=new HashMap<ImportLane,List<CommercialRateExcel.Candidate>>();
        for (var candidate : candidates) {
            if (candidate.hasError()) continue;
            Terms terms=candidate.terms();
            ImportLane lane=importLane(terms.origin(),terms.destination(),terms.equipment(),terms.serviceType());
            var window=new RateWindow(terms.effectiveFrom(),terms.effectiveTo());
            String field=candidate.input().cell("effective_from")==null ? "origin" : "effective_from";
            var matching=existing.getOrDefault(lane,List.of());
            if (matching.stream().anyMatch(window::startsWith)) {
                candidate.error(field,"ALREADY_EXISTS",copy(rtl,"This contract already has a rate for the same lane, selectors and effective date.",
                    "يحتوي هذا العقد على سعر للمسار وخيارات المطابقة وتاريخ السريان نفسها."));
            } else if (matching.stream().anyMatch(window::overlaps)) {
                candidate.warning(field,"OVERLAPPING_DATES",copy(rtl,"The validity dates overlap an existing rate version. Review the dates before importing.",
                    "تتداخل فترة الصلاحية مع إصدار سعر قائم. راجع التواريخ قبل الاستيراد."));
            }
            var earlier=batch.computeIfAbsent(lane,unused -> new ArrayList<>());
            var duplicate=earlier.stream().filter(previous -> window.from().equals(previous.terms().effectiveFrom())).findFirst();
            if (duplicate.isPresent()) {
                int row=duplicate.orElseThrow().input().row();
                candidate.error(field,"DUPLICATE_IN_FILE",copy(rtl,"The lane, selectors and effective date duplicate row "+row+".",
                    "المسار وخيارات المطابقة وتاريخ السريان مكررة في الصف "+row+"."));
            } else {
                earlier.stream().filter(previous -> window.overlaps(
                    new RateWindow(previous.terms().effectiveFrom(),previous.terms().effectiveTo()))).findFirst()
                    .ifPresent(previous -> candidate.warning(field,"OVERLAPPING_DATES",
                        copy(rtl,"The validity dates overlap row "+previous.input().row()+".",
                            "تتداخل فترة الصلاحية مع الصف "+previous.input().row()+".")));
            }
            earlier.add(candidate);
        }
    }

    private static ImportLane importLane(String origin,String destination,String equipment,String service) {
        return new ImportLane(origin.strip().toLowerCase(Locale.ROOT),destination.strip().toLowerCase(Locale.ROOT),
            equipmentSelector(equipment),clean(service));
    }

    CommercialRateQuote quoteOrder(UUID tenantId, UUID branchId, UUID orderId) {
        return quote(tenantId,branchId,new QuoteInput(orderId,null,null,null,null,null,null,null,null,null,null,null,null,null));
    }

    CommercialRateQuote quote(UUID tenantId, UUID branchId, QuoteInput request) {
        return pricing.preview(store.scope(tenantId,branchId),request);
    }

    private UUID createContract(Scope scope, UUID customerId, String contractCode, String contractName) {
        store.customer(scope,customerId);
        String code = clean(contractCode);
        String name = clean(contractName);
        if (code == null || name == null || name.length()>180) throw invalid("Enter the contract code and name");
        String canonicalCode = code.toUpperCase(Locale.ROOT);
        if (!canonicalCode.matches("[A-Z0-9][A-Z0-9_.-]{0,39}")) throw invalid("Use up to 40 letters, numbers, dots, underscores or hyphens for the contract code");
        UUID id = jdbc.query("""
            INSERT INTO commercial_contracts(tenant_id,branch_id,customer_id,code,name)
            VALUES (?,?,?,?,?) ON CONFLICT (tenant_id,branch_id,code) DO NOTHING RETURNING id
            """, rs -> rs.next() ? rs.getObject(1,UUID.class) : null,scope.tenant(),scope.branch(),customerId,canonicalCode,name);
        if (id == null) throw conflict("Contract code already exists. Select the existing contract to add another rate");
        return id;
    }

    private UUID contract(Scope scope, UUID contractId) {
        return jdbc.query("""
            SELECT id FROM commercial_contracts WHERE tenant_id=? AND branch_id=? AND id=?
            """, (rs,row) -> rs.getObject(1,UUID.class),scope.tenant(),scope.branch(),contractId)
            .stream().findFirst().orElseThrow(() -> missing("Contract"));
    }

    private UUID insert(Scope scope, UUID actor, UUID contract, Terms input) {
        int version = jdbc.queryForObject("""
            SELECT COALESCE(max(version_no),0)+1 FROM commercial_rate_versions WHERE tenant_id=? AND branch_id=? AND contract_id=?
            """,Integer.class,scope.tenant(),scope.branch(),contract);
        Object[] terms = values(scope,input);
        Object[] params = new Object[terms.length+4];
        params[0]=scope.tenant();
        params[1]=scope.branch();
        params[2]=contract;
        params[3]=version;
        System.arraycopy(terms,0,params,4,terms.length);
        UUID id = jdbc.queryForObject("""
            INSERT INTO commercial_rate_versions(tenant_id,branch_id,contract_id,version_no,origin,destination,equipment,
                service_type,basis,currency,unit_rate,variable_km_rate,minimum_charge,fuel_surcharge_pct,effective_from,effective_to,notes,
                lane_id,origin_zone_id,destination_zone_id,minimum_tonnes,below_tonnes)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
            """,UUID.class,params);
        replaceCharges(scope,id,input.accessorials());
        store.audit(scope,actor,"commercial.rate.created","commercial_rate_version",id,null);
        return id;
    }

    private void replaceCharges(Scope scope, UUID rateId, List<ChargeInput> charges) {
        jdbc.update("DELETE FROM commercial_rate_accessorials WHERE tenant_id=? AND branch_id=? AND rate_version_id=?",
            scope.tenant(),scope.branch(),rateId);
        for (ChargeInput charge : charges == null ? List.<ChargeInput>of() : charges) {
            jdbc.update("INSERT INTO commercial_rate_accessorials(tenant_id,branch_id,rate_version_id,code,amount) VALUES (?,?,?,?,?)",
                scope.tenant(),scope.branch(),rateId,charge.code(),charge.amount());
        }
    }

    private Object[] values(Scope scope,Terms input) {
        String origin=clean(input.origin()),destination=clean(input.destination());
        if (input.laneId()!=null) {
            var lane=masters.requireActive(scope.tenant(),scope.branch(),input.laneId(),"LANE").details();
            origin=masters.requireActive(scope.tenant(),scope.branch(),UUID.fromString(lane.path("originId").asText()),"LOCATION").name();
            destination=masters.requireActive(scope.tenant(),scope.branch(),UUID.fromString(lane.path("destinationId").asText()),"LOCATION").name();
        } else if (input.originZoneId()!=null) {
            origin=masters.requireActive(scope.tenant(),scope.branch(),input.originZoneId(),"ZONE").name();
            destination=masters.requireActive(scope.tenant(),scope.branch(),input.destinationZoneId(),"ZONE").name();
        }
        return new Object[]{origin,destination,equipmentSelector(input.equipment()),clean(input.serviceType()),
            input.basis(),input.currency(),input.unitRate(),orZero(input.variableKmRate()),orZero(input.minimumCharge()),
            orZero(input.fuelSurchargePct()),input.effectiveFrom(),input.effectiveTo(),clean(input.notes()),input.laneId(),
            input.originZoneId(),input.destinationZoneId(),input.minimumTonnes(),input.belowTonnes()};
    }

    private void validate(Scope scope, Terms input) {
        if (!scope.currency().equals(input.currency())) throw new RateFieldError("currency","INVALID_VALUE",
            "Use the tenant billing currency ("+scope.currency()+")","استخدم عملة الفوترة للمؤسسة ("+scope.currency()+").");
        if ((input.originZoneId()==null)!=(input.destinationZoneId()==null)
            || (input.laneId()!=null && input.originZoneId()!=null)) throw invalid("Choose one saved lane or both pricing zones");
        if (input.laneId()==null && input.originZoneId()==null && (clean(input.origin())==null || clean(input.destination())==null))
            throw new RateFieldError(clean(input.origin())==null ? "origin" : "destination","REQUIRED",
                "Enter both route locations or choose a saved lane or zone pair","أدخل نقطتي المسار أو اختر مساراً محفوظاً أو زوج مناطق.");
        if (input.minimumTonnes()!=null && input.belowTonnes()!=null && input.belowTonnes().compareTo(input.minimumTonnes())<=0)
            throw invalid("The slab upper weight must exceed the minimum weight");
        if (input.effectiveTo() != null && input.effectiveTo().isBefore(input.effectiveFrom())) {
            throw new RateFieldError("effective_to","INVALID_DATE_RANGE","The end date cannot be earlier than the start date",
                "لا يمكن أن يسبق تاريخ الانتهاء تاريخ السريان.");
        }
        boolean mixed = "MIXED_TARIFF".equals(input.basis());
        if (mixed != (orZero(input.variableKmRate()).signum()>0)) {
            throw new RateFieldError("variable_km_rate","INVALID_VALUE",
                mixed ? "Enter the variable per-kilometre rate for a mixed tariff" : "A variable kilometre rate applies to mixed tariffs",
                mixed ? "أدخل السعر المتغير لكل كيلومتر للتعرفة المختلطة." : "يُستخدم السعر المتغير لكل كيلومتر للتعرفة المختلطة فقط.");
        }
        Set<String> codes = new HashSet<>();
        if (input.accessorials() != null) for (ChargeInput charge : input.accessorials()) {
            if (charge == null || !codes.add(charge.code())) throw invalid("Enter at most one amount per accessorial type");
            try {
                this.codes.requireAccessorial(scope.tenant(),scope.branch(),charge.code());
            } catch (ResponseStatusException failure) {
                if (failure.getStatusCode()!=HttpStatus.BAD_REQUEST) throw failure;
                throw new RateFieldError(charge.code().toLowerCase(Locale.ROOT),"UNKNOWN_MASTER",
                    failure.getReason(),"استخدم رمز رسوم مبيعات نشطاً لهذا الفرع.");
            }
        }
    }

    private static String transition(Rate rate, String from, String to) {
        if (!from.equals(rate.status())) throw conflict("This action is unavailable from the current rate status");
        return to;
    }

    static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    private static String equipmentSelector(String value) { return "ANY".equals(value) ? null : clean(value); }
    private static BigDecimal orZero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
    private static String copy(boolean rtl,String en,String ar) { return rtl ? ar : en; }

    private record ImportKey(String origin,String destination,String equipment,String service,LocalDate from) { }
    private record ImportLane(String origin,String destination,String equipment,String service) { }
    private record RateWindow(LocalDate from,LocalDate to) {
        boolean startsWith(RateWindow other) { return from.equals(other.from); }
        boolean overlaps(RateWindow other) {
            return (to==null || !other.from.isAfter(to)) && (other.to==null || !from.isAfter(other.to));
        }
    }
    private static final class RateFieldError extends ResponseStatusException {
        private final String field;
        private final String code;
        private final String arabic;

        RateFieldError(String field,String code,String message,String arabic) {
            super(HttpStatus.BAD_REQUEST,message);
            this.field=field;
            this.code=code;
            this.arabic=arabic;
        }
    }
    private List<TariffPlace> tariffPlaces(Scope scope,String kind) {
        return masters.list(scope.tenant(),scope.branch(),kind).stream().filter(com.tmsone.platform.master.MasterCatalog.Entry::active)
            .map(row->new TariffPlace(row.id(),row.code(),row.name(),row.nameAr())).toList();
    }
    record TariffPlace(UUID id,String code,String name,String nameAr) { }
    record Imported(UUID contractId, int importedRows) { }
}
