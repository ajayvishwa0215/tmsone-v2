package com.tmsone.platform.master;

import static com.tmsone.platform.master.MasterCatalog.invalid;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class MasterDataValidation {
    private static final Set<String> STEPS=Set.of("ORDER_CREATED","BOOKED","DISPATCHED","ARRIVED_PICKUP","PICKUP_COMPLETED",
        "IN_TRANSIT","ARRIVED_DELIVERY","POD_RECORDED","PARTIAL_DELIVERY_RECORDED","DELIVERED","CLOSED");
    private static final Set<String> COSTS=Set.of("FUEL","DRIVER","MAINTENANCE","PARTS","LABOUR","TYRES","TOLLS",
        "SUBCONTRACTOR","LOADING","UNLOADING","INSURANCE","LEASE_DEPRECIATION","OWNERSHIP","OTHER");
    private static final Map<String,String> FIELDS=Map.ofEntries(
        Map.entry("LOCATION","type address latitude longitude geofenceRadiusM operatingFrom operatingTo contactName contactPhone dockInstructions zoneId dwellMinutes"),
        Map.entry("ZONE","region countryCode"),
        Map.entry("LANE","originId destinationId distanceKm transitMinutes tollCheckpoints"),
        Map.entry("CONSIGNEE","customerId locationId contactName contactPhone contactEmail podMethod"),
        Map.entry("COMMODITY","unit lengthCm widthCm heightCm unitWeightKg temperatureClass minTemperatureC maxTemperatureC hazmat hazmatClass"),
        Map.entry("HANDLING_UNIT","lengthCm widthCm heightCm tareKg stackable rotatable maxStackLayers"),
        Map.entry("GPS_DEVICE","imei serial model protocol simNumber vehicleId connectorId"),
        Map.entry("CONTAINER","sizeFt containerType tareTonnes maxPayloadTonnes trailerId"),
        Map.entry("CHARGE_CODE","unit basis taxCategory taxCategoryId usage"),
        Map.entry("TAX_CATEGORY","components"),
        Map.entry("EXPENSE_CODE","costCategory"),
        Map.entry("MILESTONE_TEMPLATE","serviceType steps slaMinutes evidence"),
        Map.entry("REASON_CODE","context requiresNotes"),
        Map.entry("DOCUMENT_TYPE","appliesTo validityDays reminderDays blocking evidence"),
        Map.entry("DEPARTMENT","description"),
        Map.entry("MEASUREMENT_UNIT","symbol dimension conversionFactor"),
        Map.entry("SUPPLIER","countryCode city address postalCode email contactName contactPhone taxRegistration paymentTermsDays"),
        Map.entry("FOREMAN","departmentId contactPhone email"),
        Map.entry("SALESPERSON","departmentId contactPhone email"),
        Map.entry("VESSEL","imo flagCountry operator"),
        Map.entry("CONSIGNOR","customerId countryCode city address postalCode contactPhone sitePhone fax website"),
        Map.entry("VEHICLE_TYPE","equipment description"),
        Map.entry("TRAILER_TYPE","equipment description"),
        Map.entry("PART_TYPE","description")
    );
    static final Set<String> KINDS=FIELDS.keySet();

    static List<String> fields(String kind) {
        return List.of(FIELDS.get(kind).split(" "));
    }

    private final MasterCatalog catalog;
    private final JdbcTemplate jdbc;

    MasterDataValidation(MasterCatalog catalog,JdbcTemplate jdbc) {
        this.catalog=catalog;
        this.jdbc=jdbc;
    }

    JsonNode validate(UUID tenant,UUID branch,String kind,JsonNode input,boolean active) {
        if (!(input instanceof ObjectNode fields) || fields.toString().length()>16_000) {
            throw invalid("Enter valid master record details");
        }
        Set<String> allowed=Set.copyOf(fields(kind));
        for (var property:fields.properties()) {
            String name=property.getKey();
            if (!allowed.contains(name)) throw invalid("Unknown detail field "+name);
            JsonNode value=property.getValue();
            if (value.isTextual() && value.asText().length()>2000) throw invalid("Detail field is too long: "+name);
        }
        switch (kind) {
            case "LOCATION" -> {
                boolean hasLat=number(fields,"latitude",-90,90,false);
                boolean hasLon=number(fields,"longitude",-180,180,false);
                if (hasLat!=hasLon) throw invalid("Provide both latitude and longitude");
                number(fields,"geofenceRadiusM",1,50000,false);
                number(fields,"dwellMinutes",0,1440,false);
                time(fields,"operatingFrom");
                time(fields,"operatingTo");
                if (present(fields,"operatingFrom")!=present(fields,"operatingTo")) throw invalid("Provide both operating hours");
                master(tenant,branch,fields,"zoneId","ZONE",false,active);
            }
            case "ZONE" -> {
                if (present(fields,"countryCode") && !text(fields,"countryCode").matches("[A-Z]{2}"))
                    throw invalid("Use a two-letter country code");
            }
            case "LANE" -> {
                var origin=master(tenant,branch,fields,"originId","LOCATION",true,active);
                var destination=master(tenant,branch,fields,"destinationId","LOCATION",true,active);
                if (origin.equals(destination)) throw invalid("Choose different origin and destination locations");
                number(fields,"distanceKm",0.01,20_000,false);
                number(fields,"transitMinutes",1,100800,false);
            }
            case "CONSIGNEE" -> {
                related(tenant,branch,fields,"customerId",
                    "SELECT EXISTS(SELECT 1 FROM transport_customers WHERE tenant_id=? AND branch_id=? AND id=?)",true);
                master(tenant,branch,fields,"locationId","LOCATION",true,active);
                choice(fields,"podMethod",false,"SIGNATURE","RECEIVER_SIGNED","STAMP","PHOTO","OTP","DIGITAL_CONFIRMATION","NONE");
            }
            case "COMMODITY" -> {
                dimensions(fields);
                number(fields,"unitWeightKg",0.001,90000,false);
                boolean min=number(fields,"minTemperatureC",-100,100,false);
                boolean max=number(fields,"maxTemperatureC",-100,100,false);
                if (min!=max || (min && fields.path("minTemperatureC").asDouble()>fields.path("maxTemperatureC").asDouble()))
                    throw invalid("Provide a valid minimum and maximum temperature");
                bool(fields,"hazmat");
                if (fields.path("hazmat").asBoolean() && text(fields,"hazmatClass").isBlank())
                    throw invalid("Enter a dangerous goods classification");
            }
            case "HANDLING_UNIT" -> {
                dimensions(fields);
                number(fields,"tareKg",0,90000,false);
                number(fields,"maxStackLayers",1,10,false);
                bool(fields,"stackable");
                bool(fields,"rotatable");
            }
            case "GPS_DEVICE" -> {
                if (present(fields,"imei") && !text(fields,"imei").matches("[0-9]{15}"))
                    throw invalid("Enter a 15-digit IMEI");
                related(tenant,branch,fields,"vehicleId",
                    "SELECT EXISTS(SELECT 1 FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=? AND kind='VEHICLE')",false);
                related(tenant,branch,fields,"connectorId",
                    "SELECT EXISTS(SELECT 1 FROM integration_connectors WHERE tenant_id=? AND branch_id=? AND id=?)",false);
                if (present(fields,"vehicleId")!=present(fields,"connectorId"))
                    throw invalid("Assign both a vehicle and connector to enroll a GPS device");
            }
            case "CONTAINER" -> {
                if (!List.of(20,40,45).contains(fields.path("sizeFt").asInt(-1))) throw invalid("Select a 20, 40 or 45 foot container");
                choice(fields,"containerType",true,"DRY","REEFER","OPEN_TOP","TANK","FLAT_RACK","OTHER");
                number(fields,"tareTonnes",0.001,80,true);
                number(fields,"maxPayloadTonnes",0.001,80,false);
                related(tenant,branch,fields,"trailerId",
                    "SELECT EXISTS(SELECT 1 FROM transport_resources WHERE tenant_id=? AND branch_id=? AND id=? AND kind='TRAILER')",false);
            }
            case "CHARGE_CODE" -> {
                choice(fields,"usage",true,"SELL","BUY","BOTH");
                return chargeTaxCategory(tenant,branch,fields,active);
            }
            case "TAX_CATEGORY" -> {
                ObjectNode normalized = fields.deepCopy();
                var array = normalized.putArray("components");
                for (var component : taxComponents(fields)) {
                    var row = array.addObject().put("code",component.code()).put("name",component.name())
                        .put("rate",component.rate());
                    if (component.nameAr()!=null) row.put("nameAr",component.nameAr());
                }
                return normalized;
            }
            case "EXPENSE_CODE" -> {
                if (!COSTS.contains(text(fields,"costCategory"))) throw invalid("Select an existing cost allocation category");
            }
            case "MILESTONE_TEMPLATE" -> {
                JsonNode steps=fields.path("steps");
                Set<String> found=new HashSet<>();
                if (!steps.isArray() || steps.isEmpty()) throw invalid("Choose at least one milestone");
                for (JsonNode step:steps)
                    if (!STEPS.contains(step.asText("")) || !found.add(step.asText("")))
                        throw invalid("Choose distinct milestones from the supported lifecycle");
                number(fields,"slaMinutes",1,100800,false);
            }
            case "REASON_CODE" -> {
                choice(fields,"context",true,"DELAY","FAILED_DELIVERY","PARTIAL_DELIVERY","RETURN","DAMAGE","HOLD","CANCELLATION");
                bool(fields,"requiresNotes");
            }
            case "DOCUMENT_TYPE" -> {
                choice(fields,"appliesTo",true,"VEHICLE","TRAILER","DRIVER","CARRIER","TRIP","LANE");
                number(fields,"validityDays",1,3650,false);
                number(fields,"reminderDays",0,365,false);
                bool(fields,"blocking");
            }
            case "CONSIGNOR" -> {
                related(tenant,branch,fields,"customerId",
                    "SELECT EXISTS(SELECT 1 FROM transport_customers WHERE tenant_id=? AND branch_id=? AND id=?)",true);
                country(fields,"countryCode");
                if (!present(fields,"city")) throw invalid("Enter the consignor city");
            }
            case "SUPPLIER" -> {
                country(fields,"countryCode");
                number(fields,"paymentTermsDays",0,365,false);
            }
            case "FOREMAN","SALESPERSON" -> master(tenant,branch,fields,"departmentId","DEPARTMENT",false,active);
            case "VESSEL" -> {
                country(fields,"flagCountry");
                if (present(fields,"imo") && !text(fields,"imo").matches("[0-9]{7}")) throw invalid("Enter a seven-digit IMO number");
            }
            case "MEASUREMENT_UNIT" -> {
                choice(fields,"dimension",true,"COUNT","WEIGHT","VOLUME","LENGTH","TIME");
                number(fields,"conversionFactor",0.000001,1_000_000,true);
            }
            case "VEHICLE_TYPE","TRAILER_TYPE" ->
                choice(fields,"equipment",false,"CURTAIN_SIDE","REEFER","FLATBED","TANKER","LOWBED","BOX_TRUCK","ANY");
            case "DEPARTMENT","PART_TYPE" -> { }
            default -> throw invalid("Unknown master data kind");
        }
        return fields;
    }

    void ensureNoActiveDependents(UUID tenant,UUID branch,UUID id) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM master_data_records WHERE tenant_id=? AND branch_id=? AND active AND
              cast(? AS text) IN (details->>'zoneId',details->>'locationId',details->>'originId',details->>'destinationId',
                  details->>'departmentId',details->>'taxCategoryId'))
            """,Boolean.class,tenant,branch,id))) throw invalid("Deactivate or update the master records that still reference this record");
    }

    private ObjectNode chargeTaxCategory(UUID tenant,UUID branch,ObjectNode fields,boolean active) {
        ObjectNode normalized = fields.deepCopy();
        UUID id = id(fields,"taxCategoryId",false);
        if (id==null) {
            normalized.remove("taxCategoryId");
            if (present(fields,"taxCategory") && !fields.path("taxCategory").isTextual()) {
                throw invalid("Enter a valid taxCategory or choose a category for this branch");
            }
        } else {
            var category = catalog.find(tenant,branch,id,"TAX_CATEGORY")
                .filter(record -> !active || record.active())
                .orElseThrow(() -> invalid("Select a valid taxCategoryId for this branch"));
            normalized.put("taxCategoryId",category.id().toString());
            normalized.put("taxCategory",category.code());
        }
        return normalized;
    }

    static List<MasterCatalog.TaxComponent> taxComponents(JsonNode details) {
        JsonNode components = details.path("components");
        if (!components.isArray() || components.isEmpty() || components.size()>20) {
            throw invalid("Enter between 1 and 20 tax components");
        }
        Set<String> codes = new HashSet<>();
        List<MasterCatalog.TaxComponent> validated = new ArrayList<>(components.size());
        for (JsonNode component : components) {
            if (!component.isObject() || component.properties().stream().anyMatch(property ->
                    !Set.of("code","name","nameAr","rate").contains(property.getKey()))) {
                throw invalid("Enter valid tax components");
            }
            String code = componentName(component,"code",true,40).toUpperCase(Locale.ROOT);
            if (!code.matches("[A-Z0-9][A-Z0-9_.-]{0,39}") || !codes.add(code)) {
                throw invalid("Use distinct tax component codes of up to 40 letters, numbers, dots, underscores or hyphens");
            }
            String name = componentName(component,"name",true,180);
            String nameAr = componentName(component,"nameAr",false,180);
            JsonNode rateValue = component.path("rate");
            if (!rateValue.isNumber()) throw invalid("Enter a tax component rate between 0 and 100 with up to four decimal places");
            BigDecimal rate = rateValue.decimalValue().stripTrailingZeros();
            if (rate.signum()<0 || rate.compareTo(BigDecimal.valueOf(100))>0 || rate.scale()>4) {
                throw invalid("Enter a tax component rate between 0 and 100 with up to four decimal places");
            }
            validated.add(new MasterCatalog.TaxComponent(code,name,nameAr,rate));
        }
        return List.copyOf(validated);
    }

    private static String componentName(JsonNode component,String field,boolean required,int max) {
        if (!required && !present(component,field)) return null;
        JsonNode value = component.path(field);
        String text = value.asText("").strip();
        if (!value.isTextual() || text.isEmpty() || text.length()>max || text.indexOf('\0')>=0) {
            throw invalid("Enter a valid tax component "+field+" of up to "+max+" characters");
        }
        return text;
    }

    private UUID master(UUID tenant,UUID branch,JsonNode fields,String key,String kind,boolean required,boolean active) {
        UUID id=id(fields,key,required);
        if (id!=null && catalog.find(tenant,branch,id,kind).filter(record->!active||record.active()).isEmpty())
            throw invalid("Select a valid "+key+" for this branch");
        return id;
    }

    private void related(UUID tenant,UUID branch,JsonNode fields,String key,String query,boolean required) {
        UUID id=id(fields,key,required);
        if (id!=null && !Boolean.TRUE.equals(jdbc.queryForObject(query,Boolean.class,tenant,branch,id)))
            throw invalid("Select a valid "+key+" for this branch");
    }

    private static UUID id(JsonNode fields,String key,boolean required) {
        if (!present(fields,key) && !required) return null;
        try { return UUID.fromString(text(fields,key)); }
        catch (IllegalArgumentException error) { throw invalid("Choose a valid "+key); }
    }

    private static void dimensions(JsonNode fields) {
        for (String dimension:List.of("lengthCm","widthCm","heightCm")) number(fields,dimension,0.01,5000,false);
    }

    private static void choice(JsonNode fields,String key,boolean required,String... options) {
        if ((required||present(fields,key)) && !List.of(options).contains(text(fields,key))) throw invalid("Select a valid "+key);
    }

    private static String text(JsonNode fields,String key) { return fields.path(key).asText(""); }
    private static void country(JsonNode fields,String key) {
        if (present(fields,key) && !text(fields,key).matches("[A-Z]{2}")) throw invalid("Use a two-letter country code");
    }
    private static boolean present(JsonNode fields,String key) {
        JsonNode value=fields.path(key);
        return !value.isMissingNode()&&!value.isNull()&&(!value.isTextual()||!value.asText().isBlank());
    }
    private static boolean number(JsonNode fields,String key,double min,double max,boolean required) {
        if (!present(fields,key) && !required) return false;
        JsonNode value=fields.path(key);
        double number=value.asDouble(Double.NaN);
        if (!value.isNumber() || !Double.isFinite(number) || number<min || number>max)
            throw invalid("Enter a valid "+key+" between "+min+" and "+max);
        return true;
    }
    private static void bool(JsonNode fields,String key) {
        if (present(fields,key) && !fields.path(key).isBoolean()) throw invalid("Choose yes or no for "+key);
    }
    private static void time(JsonNode fields,String key) {
        if (!present(fields,key)) return;
        try { LocalTime.parse(text(fields,key)); }
        catch (DateTimeParseException error) { throw invalid("Enter a valid time for "+key); }
    }
}
