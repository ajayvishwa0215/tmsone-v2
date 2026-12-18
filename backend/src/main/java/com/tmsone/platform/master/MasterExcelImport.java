package com.tmsone.platform.master;

import com.tmsone.platform.shared.ExcelImport;
import com.tmsone.platform.shared.ExcelImport.Created;
import com.tmsone.platform.shared.ExcelImport.InputRow;
import com.tmsone.platform.shared.ExcelImport.Issue;
import com.tmsone.platform.shared.ExcelImport.Report;
import com.tmsone.platform.shared.ExcelImport.Row;
import com.tmsone.platform.shared.ExcelImport.TemplateSheet;
import com.tmsone.platform.transport.TransportCatalog;
import com.tmsone.platform.transport.TransportInputs.CustomerInput;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
class MasterExcelImport {
    private static final int MAX_ROWS = 500;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> INTEGERS = Set.of("geofenceRadiusM","dwellMinutes","transitMinutes","maxStackLayers",
        "sizeFt","slaMinutes","validityDays","reminderDays","paymentTermsDays","creditTermsDays");
    private static final Set<String> NUMBERS = Set.of("latitude","longitude","distanceKm","lengthCm","widthCm","heightCm",
        "unitWeightKg","minTemperatureC","maxTemperatureC","tareKg","tareTonnes","maxPayloadTonnes","conversionFactor");
    private static final Set<String> BOOLEANS = Set.of("active","hazmat","stackable","rotatable","requiresNotes","blocking");
    private static final Set<String> TOKENS = Set.of("type","countryCode","flagCountry","podMethod","containerType","usage",
        "unit","basis","costCategory","serviceType","context","appliesTo","dimension","equipment","notificationPreference");
    private static final List<String> CUSTOMER_FIELDS = List.of("contact","email","phone","billingAddress","trn",
        "creditTermsDays","slaNotes","notificationPreference");
    private static final Map<String,List<String>> REQUIRED_DETAILS = Map.ofEntries(
        Map.entry("LANE",List.of("origin_code","destination_code")),
        Map.entry("CONSIGNEE",List.of("customer_code","location_code")),
        Map.entry("CONTAINER",List.of("size_ft","container_type","tare_tonnes")),
        Map.entry("CHARGE_CODE",List.of("usage","basis","unit")),
        Map.entry("EXPENSE_CODE",List.of("cost_category")),
        Map.entry("MILESTONE_TEMPLATE",List.of("steps")),
        Map.entry("REASON_CODE",List.of("context")),
        Map.entry("DOCUMENT_TYPE",List.of("applies_to")),
        Map.entry("CONSIGNOR",List.of("customer_code","city")),
        Map.entry("MEASUREMENT_UNIT",List.of("dimension","conversion_factor"))
    );
    private static final Map<String,Relation> RELATIONS = Map.ofEntries(
        Map.entry("zoneId",new Relation("zone_code","ZONE")),
        Map.entry("originId",new Relation("origin_code","LOCATION")),
        Map.entry("destinationId",new Relation("destination_code","LOCATION")),
        Map.entry("locationId",new Relation("location_code","LOCATION")),
        Map.entry("customerId",new Relation("customer_code","CUSTOMER")),
        Map.entry("departmentId",new Relation("department_code","DEPARTMENT")),
        Map.entry("vehicleId",new Relation("vehicle_code","VEHICLE")),
        Map.entry("trailerId",new Relation("trailer_code","TRAILER")),
        Map.entry("taxCategoryId",new Relation("tax_category_code","TAX_CATEGORY")),
        Map.entry("connectorId",new Relation("connector_key","CONNECTOR"))
    );

    private final MasterCatalog catalog;
    private final TransportCatalog transport;
    private final Validator validator;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate writes;

    MasterExcelImport(MasterCatalog catalog,TransportCatalog transport,Validator validator,JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager) {
        this.catalog=catalog;
        this.transport=transport;
        this.validator=validator;
        this.jdbc=jdbc;
        this.writes=new TransactionTemplate(transactionManager);
    }

    static String checkedKind(String kind) {
        if ("TAX_CATEGORY".equals(kind)) throw MasterCatalog.invalid("Use Tax Categories in Master Data to enter the individual tax components");
        return "CUSTOMER".equals(kind) ? kind : MasterCatalog.kind(kind);
    }

    ResponseEntity<byte[]> template(UUID tenant,String kind,boolean rtl) {
        String country=jdbc.queryForObject("SELECT trim(country_code) FROM tenants WHERE id=?",String.class,tenant);
        var fields=fields(kind);
        var instructions=new ArrayList<String>();
        instructions.add(rtl ? "أدخل سجلاً جديداً في كل صف. يتطلب كل سجل رمزاً فريداً واسماً."
            : "Enter one new record per row. Each record needs a unique code and a name.");
        instructions.add(rtl ? "استخدم رموز السجلات المرتبطة في هذا الفرع، وحافظ على عناوين الأعمدة."
            : "Use the codes of linked records in this branch. Keep the template headers.");
        instructions.add(rtl ? "اترك active فارغاً للسجل النشط، أو أدخل TRUE أو FALSE."
            : "Leave active blank to create an active record, or enter TRUE or FALSE.");
        instructions.add(rtl ? "استخدم تنسيق النص للأكواد ومعرّفات الأجهزة وأرقام الهاتف التي تبدأ بصفر."
            : "Use text cells for codes, device identifiers, and phone numbers that start with zero.");
        List<String> required=REQUIRED_DETAILS.getOrDefault(kind,List.of());
        if (!required.isEmpty()) {
            instructions.add((rtl ? "حقول إضافية مطلوبة: " : "Additional required columns: ") + String.join(", ", required));
        }
        if ("MILESTONE_TEMPLATE".equals(kind)) {
            instructions.add(rtl ? "افصل رموز المراحل بفاصلة مثل ORDER_CREATED,BOOKED,DISPATCHED."
                : "Separate milestone codes with commas, for example ORDER_CREATED,BOOKED,DISPATCHED.");
        }
        if ("LOCATION".equals(kind)) {
            instructions.add(rtl ? "أدخل أوقات العمل بتنسيق HH:mm، مثل 08:00."
                : "Enter operating hours in HH:mm format, for example 08:00.");
        }
        return ExcelImport.template("tmsOne.ai-" + kind.toLowerCase(Locale.ROOT).replace('_','-') + "-import-template.xlsx",
            rtl,List.of(new TemplateSheet(sheet(kind),fields.stream().map(MasterExcelImport::column).toList(),example(kind,rtl,country))),instructions);
    }

    private static Map<String,String> example(String kind,boolean rtl,String country) {
        return switch (kind) {
            case "CUSTOMER" -> exampleRow(kind,rtl,"Dune Crest Trading","تجارة قمة الكثبان",Map.of(
                "contact","Mariam Khalil","email","orders@dune-crest.example","billing_address","Central Business District",
                "credit_terms_days","30"));
            case "LOCATION" -> exampleRow(kind,rtl,"Dispatch Warehouse","مستودع الشحن",Map.of(
                "type","WAREHOUSE","address","Port District","geofence_radius_m","150","operating_from","08:00",
                "operating_to","18:00","dwell_minutes","45","dock_instructions","Book a dock before arrival"));
            case "ZONE" -> exampleRow(kind,rtl,"Western Region","المنطقة الغربية",Map.of("region","Central","country_code",country));
            case "LANE" -> exampleRow(kind,rtl,"Port to City","الميناء إلى المدينة",Map.of(
                "origin_code","EXAMPLE-LOCATION","destination_code","EXAMPLE-DROP","distance_km","35","transit_minutes","50"));
            case "CONSIGNEE" -> exampleRow(kind,rtl,"Dune Crest Receiving","قسم الاستلام في قمة الكثبان",Map.of(
                "customer_code","EXAMPLE-CUSTOMER","location_code","EXAMPLE-DROP","pod_method","SIGNATURE",
                "contact_email","receiving@dune-crest.example"));
            case "COMMODITY" -> exampleRow(kind,rtl,"Boxed pump assembly","مجموعة مضخة معبأة",Map.of(
                "unit","PIECE","length_cm","60","width_cm","40","height_cm","45","unit_weight_kg","35","hazmat","FALSE"));
            case "HANDLING_UNIT" -> exampleRow(kind,rtl,"Euro pallet","منصة تحميل أوروبية",Map.of(
                "length_cm","120","width_cm","80","height_cm","15","tare_kg","25","stackable","TRUE","max_stack_layers","2"));
            case "GPS_DEVICE" -> exampleRow(kind,rtl,"Truck GPS tracker","جهاز تتبع الشاحنات",Map.of(
                "serial","EXAMPLE-TRACKER-001","model","Fleet Tracker T1"));
            case "CONTAINER" -> exampleRow(kind,rtl,"20-foot dry container","حاوية جافة بطول 20 قدماً",Map.of(
                "size_ft","20","container_type","DRY","tare_tonnes","2.2","max_payload_tonnes","24"));
            case "CHARGE_CODE" -> exampleRow(kind,rtl,"Local haulage","نقل بري محلي",Map.of(
                "unit","TRIP","basis","PER_TRIP","usage","SELL"));
            case "EXPENSE_CODE" -> exampleRow(kind,rtl,"Trip diesel","وقود الديزل للرحلة",Map.of("cost_category","FUEL"));
            case "MILESTONE_TEMPLATE" -> exampleRow(kind,rtl,"Standard road delivery","تسليم بري قياسي",Map.of(
                "steps","ORDER_CREATED,BOOKED,DISPATCHED,POD_RECORDED,DELIVERED","sla_minutes","240"));
            case "REASON_CODE" -> exampleRow(kind,rtl,"Pickup dock occupied","رصيف التحميل مشغول",Map.of(
                "context","DELAY","requires_notes","TRUE"));
            case "DOCUMENT_TYPE" -> exampleRow(kind,rtl,"Vehicle registration","ملكية المركبة",Map.of(
                "applies_to","VEHICLE","validity_days","365","reminder_days","30","blocking","TRUE"));
            case "DEPARTMENT" -> exampleRow(kind,rtl,"Regional Dispatch","قسم التوزيع الإقليمي",Map.of(
                "description",rtl ? "تخطيط الرحلات البرية اليومية وتوزيعها" : "Daily road transport planning and dispatch"));
            case "MEASUREMENT_UNIT" -> exampleRow(kind,rtl,"Kilogram","كيلوغرام",Map.of(
                "symbol","kg","dimension","WEIGHT","conversion_factor","1"));
            case "SUPPLIER" -> exampleRow(kind,rtl,"Crescent Spares Trading","الهلال لتجارة قطع الغيار",Map.of(
                "country_code",country,"city","Central","address","Industrial District","email","sales@crescent-spares.example",
                "payment_terms_days","30"));
            case "FOREMAN" -> exampleRow(kind,rtl,"Hamad Mansoor","حمد منصور",Map.of(
                "department_code","EXAMPLE-DEPARTMENT","email","hamad@dune-crest.example"));
            case "SALESPERSON" -> exampleRow(kind,rtl,"Layla Saeed","ليلى سعيد",Map.of("email","layla@dune-crest.example"));
            case "VESSEL" -> exampleRow(kind,rtl,"MV Dune Horizon","سفينة أفق الكثبان",Map.of(
                "flag_country",country,"operator","Dune Horizon Shipping"));
            case "CONSIGNOR" -> exampleRow(kind,rtl,"Dune Crest Export Desk","مكتب التصدير في قمة الكثبان",Map.of(
                "customer_code","EXAMPLE-CUSTOMER","country_code",country,"city","Central","address","Port District"));
            case "VEHICLE_TYPE" -> exampleRow(kind,rtl,"10-ton box truck","شاحنة صندوقية حمولة 10 أطنان",Map.of(
                "equipment","BOX_TRUCK"));
            case "TRAILER_TYPE" -> exampleRow(kind,rtl,"Flatbed semi-trailer","نصف مقطورة مسطحة",Map.of("equipment","FLATBED"));
            case "PART_TYPE" -> exampleRow(kind,rtl,"Brake lining","بطانة الفرامل",Map.of(
                "description",rtl ? "بطانة بديلة لفرامل المحور الخلفي" : "Replacement rear-axle brake lining"));
            default -> throw new IllegalArgumentException("Unknown master data kind: " + kind);
        };
    }

    private static Map<String,String> exampleRow(String kind,boolean rtl,String name,String nameAr,Map<String,String> details) {
        var row=new HashMap<>(details);
        row.put("code","EXAMPLE-" + kind.replace('_','-'));
        row.put("name",rtl && "CUSTOMER".equals(kind) ? nameAr : name);
        if (!"CUSTOMER".equals(kind)) row.put("name_ar",nameAr);
        row.put("active","TRUE");
        return row;
    }

    Report review(UUID tenant,UUID branch,String kind,MultipartFile file,boolean rtl) {
        try {
            return report(validate(tenant,branch,kind,read(kind,file),rtl),List.of());
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        }
    }

    Report commit(UUID tenant,UUID branch,UUID actor,String kind,MultipartFile file,boolean rtl) {
        try {
            var rows=read(kind,file);
            return writes.execute(transaction -> {
                jdbc.queryForObject("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",UUID.class,tenant,branch);
                var batch=validate(tenant,branch,kind,rows,rtl);
                if (batch.stream().anyMatch(item -> !item.review.issues().isEmpty())) return report(batch,List.of());
                var created=new ArrayList<Created>(batch.size());
                for (int index=0; index<batch.size(); index++) {
                    var item=batch.get(index);
                    try {
                        if (item.customer!=null) {
                            var saved=transport.createCustomer(tenant,branch,actor,item.customer);
                            created.add(new Created((UUID)saved.get("id"),(String)saved.get("code")));
                        } else {
                            var saved=catalog.save(tenant,branch,actor,null,item.master);
                            created.add(new Created(saved.id(),saved.code()));
                        }
                    } catch (ResponseStatusException failure) {
                        if (!failure.getStatusCode().is4xxClientError()) throw failure;
                        item.review.issues().add(rows.get(index).issue("code","SAVE_CONFLICT",rtl
                            ? "تعذر حفظ السجل. تحقق من عدم استخدام الرمز أو معرّف الجهاز."
                            : "The record changed during import. Check whether its code or device identifier is in use."));
                        throw new SaveFailure(report(batch,List.of()),failure);
                    }
                }
                return report(batch,created);
            });
        } catch (ExcelImport.Problem problem) {
            return Report.rejected(problem.code());
        } catch (SaveFailure failure) {
            return failure.report;
        }
    }

    private static List<InputRow> read(String kind,MultipartFile file) {
        var workbook=ExcelImport.read(file);
        String sheet=sheet(kind);
        workbook.requireSheets(Set.of(sheet));
        var required=new LinkedHashSet<>(List.of("code","name"));
        required.addAll(REQUIRED_DETAILS.getOrDefault(kind,List.of()));
        var optional=new LinkedHashSet<>(fields(kind).stream().map(MasterExcelImport::column).toList());
        optional.removeAll(required);
        var rows=workbook.rows(sheet,required,optional);
        if (rows.isEmpty()) throw new ExcelImport.Problem("EMPTY_FILE");
        if (rows.size()>MAX_ROWS) throw new ExcelImport.Problem("ROW_LIMIT");
        return rows;
    }

    private List<Prepared> validate(UUID tenant,UUID branch,String kind,List<InputRow> rows,boolean rtl) {
        boolean isCustomer="CUSTOMER".equals(kind);
        String country=isCustomer ? jdbc.queryForObject("SELECT country_code FROM tenants WHERE id=?",String.class,tenant) : null;
        var mapFields=isCustomer ? CUSTOMER_FIELDS : MasterDataValidation.fields(kind);
        var codes=new HashMap<String,FirstOccurrence>();
        var devices=new HashMap<String,FirstOccurrence>();
        var prepared=new ArrayList<Prepared>(rows.size());
        for (InputRow row:rows) {
            var issues=new ArrayList<Issue>();
            String code=token(value(row,"code"));
            String name=value(row,"name");
            if (code!=null && !code.matches("[A-Z0-9][A-Z0-9_.-]{0,39}")) {
                issues.add(row.issue("code","INVALID_VALUE",rtl
                    ? "استخدم رمزاً من 1 إلى 40 حرفاً أو رقماً، ويُسمح بالنقطة والشرطة والشرطة السفلية."
                    : "Use up to 40 letters, numbers, dots, underscores, or hyphens."));
            } else if (code==null) {
                issues.add(row.issue("code","REQUIRED",null));
            } else {
                rejectDuplicate(row,issues,codes,"code",code);
                if (exists(tenant,branch,kind,code)) issues.add(row.issue("code","ALREADY_EXISTS",null));
            }
            Boolean active=parseBoolean(row,"active",issues,rtl);
            ObjectNode detail=JSON.createObjectNode();
            for (String key:mapFields) mapField(tenant,branch,row,key,detail,issues,rtl);
            for (String required:REQUIRED_DETAILS.getOrDefault(kind,List.of())) {
                if (value(row,required)==null) issues.add(row.issue(required,"REQUIRED",null));
            }

            if ("GPS_DEVICE".equals(kind)) {
                String imei=value(row,"imei");
                rejectDuplicate(row,issues,devices,"imei",imei);
                if (imei!=null && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM master_data_records
                        WHERE tenant_id=? AND branch_id=? AND kind='GPS_DEVICE' AND details->>'imei'=?)
                    """,Boolean.class,tenant,branch,imei))) issues.add(row.issue("imei","ALREADY_EXISTS",null));
            }

            Row preview=new Row(row.sheet(),row.row(),code,name,issues);
            if (isCustomer) {
                var customer=customer(code,name,active,detail);
                validateBean(row,customer,issues,rtl);
                if (customer.trn()!=null && issues.stream().noneMatch(issue -> "trn".equals(issue.field()))) {
                    try {
                        TransportCatalog.validateCustomerTaxRegistration(customer.trn(),country);
                    } catch (ResponseStatusException failure) {
                        if (!failure.getStatusCode().is4xxClientError()) throw failure;
                        issues.add(row.issue("trn","INVALID_VALUE",rtl
                            ? "أدخل رقم تسجيل ضريبي إماراتياً مكوناً من 15 رقماً." : failure.getReason()));
                    }
                }
                prepared.add(new Prepared(preview,null,customer));
            } else {
                var master=new MasterCatalog.Input(kind,code,name,value(row,"name_ar"),active,null,detail);
                validateBean(row,master,issues,rtl);
                if (issues.isEmpty()) {
                    try {
                        catalog.validateDetails(tenant,branch,kind,detail,!Boolean.FALSE.equals(active));
                    } catch (ResponseStatusException failure) {
                        if (!failure.getStatusCode().is4xxClientError()) throw failure;
                        String reason=failure.getReason();
                        String field=detailField(mapFields,reason);
                        issues.add(row.issue(field,"INVALID_MASTER_DETAILS",rtl
                            ? arabicDetail(reason,field) : reason));
                    }
                }
                prepared.add(new Prepared(preview,master,null));
            }
        }
        return prepared;
    }

    private void mapField(UUID tenant,UUID branch,InputRow row,String key,ObjectNode details,List<Issue> issues,boolean rtl) {
        String field=column(key);
        String value=value(row,field);
        if (value==null) return;
        Relation relation=RELATIONS.get(key);
        if (relation!=null) {
            UUID id=resolveLink(tenant,branch,relation.kind,value);
            if (id==null) issues.add(row.issue(field,"UNKNOWN_MASTER",null));
            else details.put(key,id.toString());
            return;
        }
        if (BOOLEANS.contains(key)) {
            Boolean flag=parseBoolean(row,field,issues,rtl);
            if (flag!=null) details.put(key,flag);
        } else if (INTEGERS.contains(key) || NUMBERS.contains(key)) {
            if (value.length()>32 || !value.matches("-?[0-9]+(\\.[0-9]+)?")) {
                issues.add(row.issue(field,"INVALID_NUMBER",null));
                return;
            }
            var number=new BigDecimal(value);
            if (INTEGERS.contains(key)) {
                try {
                    details.put(key,number.intValueExact());
                } catch (ArithmeticException error) {
                    issues.add(row.issue(field,"INVALID_NUMBER",rtl ? "أدخل عدداً صحيحاً." : "Enter a whole number."));
                }
            } else details.put(key,number);
        } else if ("steps".equals(key)) {
            var steps=details.putArray(key);
            for (String step:value.split("[,،;]",-1)) steps.add(token(step.strip()));
        } else {
            details.put(key,TOKENS.contains(key)?token(value):value);
        }
    }

    private boolean exists(UUID tenant,UUID branch,String kind,String code) {
        if ("CUSTOMER".equals(kind)) return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM transport_customers WHERE tenant_id=? AND branch_id=? AND code=?)
            """,Boolean.class,tenant,branch,code));
        return catalog.findCode(tenant,branch,kind,code).isPresent();
    }

    private UUID resolveLink(UUID tenant,UUID branch,String kind,String code) {
        return switch (kind) {
            case "CUSTOMER" -> findId("""
                SELECT id FROM transport_customers WHERE tenant_id=? AND branch_id=? AND active AND code=?
                """,tenant,branch,token(code));
            case "VEHICLE","TRAILER" -> findId("""
                SELECT id FROM transport_resources WHERE tenant_id=? AND branch_id=? AND code=? AND kind=?
                """,tenant,branch,token(code),kind);
            case "CONNECTOR" -> findId("""
                SELECT id FROM integration_connectors WHERE tenant_id=? AND branch_id=? AND connector_key=?
                    AND config->>'direction' IN ('INBOUND','BIDIRECTIONAL')
                    AND jsonb_exists(config->'domains','POSITION')
                """,tenant,branch,code.toLowerCase(Locale.ROOT));
            default -> catalog.findCode(tenant,branch,kind,token(code)).filter(MasterCatalog.Entry::active)
                .map(MasterCatalog.Entry::id).orElse(null);
        };
    }

    private UUID findId(String query,Object... values) {
        return jdbc.query(query,(rs,index) -> rs.getObject(1,UUID.class),values).stream().findFirst().orElse(null);
    }

    private void validateBean(InputRow row,Object input,List<Issue> issues,boolean rtl) {
        for (var violation:validator.validate(input)) {
            String field=column(violation.getPropertyPath().toString());
            if (issues.stream().anyMatch(issue -> field.equals(issue.field()))) continue;
            String code=switch (violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName()) {
                case "NotNull","NotBlank" -> "REQUIRED";
                case "Size" -> "TOO_LONG";
                case "Min","Max" -> "NUMBER_OUT_OF_RANGE";
                default -> "INVALID_VALUE";
            };
            issues.add(row.issue(field,code,rtl ? null : violation.getMessage()));
        }
    }

    private static String detailField(List<String> keys,String reason) {
        if (reason==null) return null;
        for (String key:keys) {
            if (reason.matches(".*\\b"+key+"\\b.*")) return column(key);
        }
        if (reason.contains("latitude")) return "latitude";
        if (reason.contains("operating hours")) return "operating_from";
        if (reason.contains("temperature")) return "min_temperature_c";
        if (reason.contains("different origin")) return "destination_code";
        if (reason.contains("IMEI")) return "imei";
        if (reason.contains("vehicle and connector")) return "connector_key";
        if (reason.contains("foot container")) return "size_ft";
        if (reason.contains("dangerous goods classification")) return "hazmat_class";
        if (reason.contains("allocation category")) return "cost_category";
        if (reason.contains("milestone")) return "steps";
        if (reason.contains("two-letter country")) return keys.contains("flagCountry") ? "flag_country" : "country_code";
        if (reason.contains("consignor city")) return "city";
        if (reason.contains("IMO number")) return "imo";
        return null;
    }

    private static String arabicDetail(String reason,String field) {
        if (reason!=null) {
            if (reason.contains("latitude")) return "أدخل خط العرض وخط الطول معاً.";
            if (reason.contains("operating hours")) return "أدخل وقت الفتح ووقت الإغلاق معاً.";
            if (reason.contains("temperature")) return "أدخل حداً أدنى وحداً أقصى صالحين لدرجة الحرارة.";
            if (reason.contains("different origin")) return "اختر موقعين مختلفين للمنشأ والوجهة.";
            if (reason.contains("15-digit IMEI")) return "أدخل رقم IMEI مكوناً من 15 رقماً.";
            if (reason.contains("vehicle and connector")) return "حدد المركبة والموصل معاً.";
            if (reason.contains("foot container")) return "اختر حاوية بطول 20 أو 40 أو 45 قدماً.";
        }
        return field==null ? "راجع تفاصيل السجل وأعد التحقق من الملف." : "تحقق من القيمة في العمود " + field + ".";
    }

    private static void rejectDuplicate(InputRow row,List<Issue> issues,Map<String,FirstOccurrence> seen,String field,String value) {
        if (value==null) return;
        var first=seen.putIfAbsent(value,new FirstOccurrence(row,issues));
        if (first==null) return;
        var issue=first.row.issue(field,"DUPLICATE_IN_FILE",null);
        if (!first.issues.contains(issue)) first.issues.add(issue);
        issues.add(row.issue(field,"DUPLICATE_IN_FILE",null));
    }

    private static Boolean parseBoolean(InputRow row,String field,List<Issue> issues,boolean rtl) {
        String value=token(value(row,field));
        if (value==null) return null;
        return switch (value) {
            case "TRUE","YES","1","نعم" -> true;
            case "FALSE","NO","0","لا" -> false;
            default -> {
                issues.add(row.issue(field,"INVALID_VALUE",rtl ? "أدخل TRUE أو FALSE." : "Enter TRUE or FALSE."));
                yield null;
            }
        };
    }

    private static CustomerInput customer(String code,String name,Boolean active,ObjectNode details) {
        return new CustomerInput(code,name,details.path("contact").asText(null),details.path("email").asText(null),
            details.path("phone").asText(null),details.path("billingAddress").asText(null),details.path("trn").asText(null),
            details.has("creditTermsDays") ? details.path("creditTermsDays").asInt() : null,details.path("slaNotes").asText(null),
            details.path("notificationPreference").asText(null),active);
    }

    private static List<String> fields(String kind) {
        return "CUSTOMER".equals(kind) ? Stream.concat(Stream.of("code","name","active"),CUSTOMER_FIELDS.stream()).toList()
            : Stream.concat(Stream.of("code","name","nameAr","active"),MasterDataValidation.fields(kind).stream()).toList();
    }

    private static String value(InputRow row,String field) {
        String value=row.value(field);
        return value==null || value.isBlank() ? null : value.strip();
    }

    private static String column(String key) {
        Relation relation=RELATIONS.get(key);
        return relation==null ? key.replaceAll("([A-Z])","_$1").toLowerCase(Locale.ROOT) : relation.column;
    }

    private static String sheet(String kind) { return "CUSTOMER".equals(kind) ? "Customers" : kind; }
    private static String token(String value) { return value==null ? null : value.toUpperCase(Locale.ROOT); }
    private static Report report(List<Prepared> rows,List<Created> created) {
        return new Report(null,rows.stream().map(Prepared::review).toList(),created);
    }

    private record Relation(String column,String kind) { }
    private record FirstOccurrence(InputRow row,List<Issue> issues) { }
    private record Prepared(Row review,MasterCatalog.Input master,CustomerInput customer) { }
    private static final class SaveFailure extends RuntimeException {
        private final Report report;
        private SaveFailure(Report report,Throwable cause) { super(cause); this.report=report; }
    }
}
