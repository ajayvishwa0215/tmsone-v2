package com.tmsone.platform.fleet;

import static com.tmsone.platform.fleet.FleetFuelService.*;
import static com.tmsone.platform.fleet.FleetOperatingData.clean;

import com.tmsone.platform.fleet.FleetOperatingData.Scope;
import com.tmsone.platform.shared.ExcelImport;
import com.tmsone.platform.shared.ExcelImport.Created;
import com.tmsone.platform.shared.ExcelImport.InputRow;
import com.tmsone.platform.shared.ExcelImport.Issue;
import com.tmsone.platform.shared.ExcelImport.Report;
import com.tmsone.platform.shared.ExcelImport.Row;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class FleetFuelExcel {
    private static final String SHEET = "Fuel";
    private static final String VEHICLE = "vehicle_registration";
    private static final String TIME = "transaction_at";
    private static final String RECEIPT = "receipt_reference";
    private static final String ODOMETER = "odometer_km";
    private static final String TRIP = "trip_reference";
    private static final String DRIVER = "driver_code";
    private static final List<String> REQUIRED = List.of(VEHICLE,TIME,"fuel_type","litres","price_per_litre",ODOMETER,RECEIPT);
    private static final List<String> OPTIONAL = List.of(TRIP,DRIVER,"fill_level","notes");
    private static final int MAX_ROWS = 1000;
    private final JdbcTemplate jdbc;
    private final FleetOperatingData data;
    private final FleetFuelService fuel;
    private final TransactionTemplate writes;

    FleetFuelExcel(JdbcTemplate jdbc, FleetOperatingData data, FleetFuelService fuel, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.data = data;
        this.fuel = fuel;
        this.writes = new TransactionTemplate(manager);
    }

    ResponseEntity<byte[]> template(boolean arabic) {
        List<String> columns = new ArrayList<>(REQUIRED);
        columns.addAll(OPTIONAL);
        var example = Map.of(
            VEHICLE,"EXAMPLE-TRUCK-01",
            TIME,"2026-12-09 08:15",
            "fuel_type","DIESEL",
            "litres","75.50",
            "price_per_litre","2.75",
            ODOMETER,"124680",
            RECEIPT,"EXAMPLE-FUEL-001",
            "fill_level","FULL",
            "notes",arabic ? "تعبئة مثال في محطة جبل علي" : "Example fill at Jebel Ali station"
        );
        return ExcelImport.template("tmsOne.ai-fuel-import-template.xlsx",arabic,
            List.of(new ExcelImport.TemplateSheet(SHEET,columns,example)),arabic ? List.of(
                "أدخل مزود بطاقة الوقود ومرجع الكشف وفترته في التطبيق. أضف إلى ورقة Fuel صفاً واحداً لكل عملية.",
                "استخدم رمز المركبة في الفرع. أدخل تاريخ Excel ووقته أو YYYY-MM-DD HH:mm بالتوقيت المحلي للفرع.",
                "قيم fuel_type هي DIESEL أو PETROL أو ADBLUE أو OTHER. قيم fill_level هي FULL أو PARTIAL أو UNKNOWN.",
                "حوّل الصيغ إلى قيم، واترك أسماء الأعمدة ثابتة. استخدم مرجع إيصال فريداً لكل مركبة. الحد الأقصى ١٠٠٠ عملية."
            ) : List.of(
                "Enter the fuel card provider, statement reference, and statement period in the application. Add one row per transaction on Fuel.",
                "Use the vehicle code for this branch. Enter a native Excel date and time or YYYY-MM-DD HH:mm in the branch time zone.",
                "Use DIESEL, PETROL, ADBLUE or OTHER for fuel_type, and FULL, PARTIAL or UNKNOWN for fill_level.",
                "Paste values and keep the column names. Use a unique receipt reference for each vehicle. Maximum 1,000 transactions."
            ));
    }

    Report process(Scope scope, String provider, String reference, String from, String to, MultipartFile file,
                   boolean arabic, boolean commit) {
        Statement statement = statement(provider,reference,from,to);
        if (statement == null) return Report.rejected("INVALID_STATEMENT");
        List<InputRow> rows;
        try {
            var workbook = ExcelImport.read(file);
            workbook.requireSheets(Set.of(SHEET));
            rows = workbook.rows(SHEET,Set.copyOf(REQUIRED),Set.copyOf(OPTIONAL));
        } catch (ExcelImport.Problem issue) {
            return Report.rejected(issue.code());
        }
        if (rows.isEmpty()) return Report.rejected("EMPTY_FILE");
        if (rows.size() > MAX_ROWS) return Report.rejected("ROW_LIMIT");
        if (!commit) return validate(scope,statement,rows,arabic).report();

        try {
            return writes.execute(status -> {
                data.lockBranch(scope);
                Batch batch = validate(scope,statement,rows,arabic);
                Report review = batch.report();
                if (!review.ready()) return review;
                var receipt = fuel.writeStatement(scope,statement.provider(),statement.reference(),statement.from(),
                    statement.to(),file,batch.inputs(),false);
                return new Report(null,review.rows(),List.of(new Created(receipt.id(),receipt.statementReference())));
            });
        } catch (StatementRowFailure failure) {
            var row = rows.stream().filter(item -> item.row() == failure.row()).findFirst().orElseThrow();
            return new Report(null,List.of(new Row(SHEET,row.row(),row.value(RECEIPT),row.value(VEHICLE),List.of(
                row.issue(ODOMETER,"FUEL_SAVE_CONFLICT",arabic
                    ? "تغيرت بيانات العملية أثناء الاستيراد. تحقّق من الإيصال والعداد ثم أعد التحقّق."
                    : "The transaction changed during import. Check the receipt and odometer, then validate again.")
            ))),List.of());
        } catch (ResponseStatusException failure) {
            if (!HttpStatus.CONFLICT.equals(failure.getStatusCode())) throw failure;
            return Report.rejected("DUPLICATE_STATEMENT");
        } catch (DuplicateKeyException failure) {
            return Report.rejected("FUEL_SAVE_CONFLICT");
        }
    }

    private Batch validate(Scope scope, Statement statement, List<InputRow> rows, boolean arabic) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM fleet_fuel_imports WHERE tenant_id=? AND branch_id=?
                AND lower(provider)=lower(?) AND lower(statement_reference)=lower(?))
            """,Boolean.class,scope.tenant(),scope.branch(),statement.provider(),statement.reference()))) {
            return new Batch(Report.rejected("DUPLICATE_STATEMENT"),List.of());
        }

        List<Review> reviews = rows.stream().map(row -> prepare(scope,statement,row,arabic)).toList();
        Map<ReceiptKey,Review> receipts = new HashMap<>();
        List<Review> prepared = new ArrayList<>();
        for (var review : reviews) {
            if (review.fill == null) continue;
            var fill = review.fill;
            var key = new ReceiptKey(fill.vehicleId(),token(fill.receiptReference()));
            Review original = receipts.putIfAbsent(key,review);
            if (original != null) {
                original.add(RECEIPT,"DUPLICATE_IN_FILE","Receipt reference repeats for this vehicle.","يتكرر مرجع الإيصال لهذه المركبة.");
                review.add(RECEIPT,"DUPLICATE_IN_FILE","Receipt reference repeats for this vehicle.","يتكرر مرجع الإيصال لهذه المركبة.");
            } else if (fuel.hasReceipt(scope,fill.vehicleId(),statement.provider(),fill.receiptReference())) {
                review.add(RECEIPT,"ALREADY_EXISTS","This provider receipt is already posted for the vehicle.",
                    "تم ترحيل إيصال هذا المزود للمركبة بالفعل.");
            }
            prepared.add(review);
        }

        prepared.sort(Comparator.comparing(review -> review.timestamp.toInstant()));
        Map<UUID,Review> preceding = new HashMap<>();
        for (var review : prepared) {
            if (!review.issues.isEmpty()) continue;
            var fill = review.fill;
            var timestamp = review.timestamp;
            var before = data.lastBefore(scope,fill.vehicleId(),timestamp,true);
            var after = data.firstAfter(scope,fill.vehicleId(),timestamp);
            var prior = preceding.get(fill.vehicleId());
            long kilometres = fill.odometerKm();
            boolean afterPrior = prior == null || (prior.timestamp.isEqual(timestamp)
                ? prior.fill.odometerKm() == kilometres : prior.fill.odometerKm() <= kilometres);
            boolean afterSaved = before == null || (before.measuredAt().isEqual(timestamp)
                ? before.kilometres() == kilometres : before.kilometres() <= kilometres);
            if (!afterPrior || !afterSaved || after != null && after.kilometres() < kilometres) {
                review.add(ODOMETER,"ODOMETER_CONFLICT","Reading conflicts with the prior or later odometer for this vehicle.",
                    "تتعارض القراءة مع قراءة عداد سابقة أو لاحقة لهذه المركبة.");
            } else {
                preceding.put(fill.vehicleId(),review);
            }
        }
        return new Batch(new Report(null,reviews.stream().map(Review::result).toList(),List.of()),
            prepared.stream().filter(row -> row.issues.isEmpty()).map(row -> new ImportRow(row.row.row(),row.fill)).toList());
    }

    private Review prepare(Scope scope, Statement statement, InputRow input, boolean arabic) {
        Review review = new Review(input,arabic);
        for (String field : REQUIRED) {
            if (input.value(field) == null) review.add(field,"REQUIRED","Enter a value.","أدخل قيمة.");
        }
        var vehicle = resource(scope,review,VEHICLE,"VEHICLE","UNKNOWN_VEHICLE",
            "Use a powered vehicle code from this branch.","استخدم رمز مركبة آلية في هذا الفرع.");
        var driver = resource(scope,review,DRIVER,"DRIVER","UNKNOWN_DRIVER",
            "Use a driver code from this branch.","استخدم رمز سائق في هذا الفرع.");
        var trip = trip(scope,review,vehicle,driver);
        LocalDateTime time = null;
        String sourceTime = input.value(TIME);
        if (sourceTime != null) {
            try {
                time = LocalDateTime.parse(sourceTime.replace(' ','T'));
                if (time.toLocalDate().isBefore(statement.from()) || time.toLocalDate().isAfter(statement.to())) {
                    review.add(TIME,"OUTSIDE_STATEMENT_PERIOD","Transaction is outside the statement period.",
                        "تقع العملية خارج فترة الكشف.");
                } else {
                    review.timestamp = pastTime(scope,time);
                }
            } catch (DateTimeException failure) {
                review.add(TIME,"INVALID_DATE_TIME","Enter an Excel date and time in the branch time zone.",
                    "أدخل تاريخ Excel ووقته بالتوقيت المحلي للفرع.");
            } catch (ResponseStatusException failure) {
                review.add(TIME,"FUTURE_TRANSACTION","Enter a transaction time that has already occurred.",
                    "أدخل وقت عملية حدثت بالفعل.");
            }
        }

        var type = token(input.value("fuel_type"));
        if (type != null && !validFuelType(type)) {
            review.add("fuel_type","INVALID_VALUE","Use DIESEL, PETROL, ADBLUE or OTHER.","استخدم DIESEL أو PETROL أو ADBLUE أو OTHER.");
        }
        var level = token(input.value("fill_level"));
        if (level != null && !validFillLevel(level)) {
            review.add("fill_level","INVALID_VALUE","Use FULL, PARTIAL or UNKNOWN.","استخدم FULL أو PARTIAL أو UNKNOWN.");
        }
        var litres = review.number("litres",FleetFuelService::validLitres,
            "Enter a positive quantity up to 1,000,000 litres with up to 3 decimal places.",
            "أدخل كمية موجبة لا تتجاوز ١٬٠٠٠٬٠٠٠ لتر وبحد أقصى ٣ منازل عشرية.");
        var price = review.number("price_per_litre",FleetFuelService::validPrice,
            "Enter a price from 0 to 100,000 with up to 4 decimal places.",
            "أدخل سعراً من صفر إلى ١٠٠٬٠٠٠ وبحد أقصى ٤ منازل عشرية.");
        var odometer = review.number(ODOMETER,value -> value.stripTrailingZeros().scale() <= 0
            && value.compareTo(BigDecimal.ZERO) >= 0 && value.compareTo(BigDecimal.valueOf(100_000_000)) <= 0,
            "Enter a whole odometer reading between 0 and 100,000,000.","أدخل قراءة عداد صحيحة من صفر إلى ١٠٠٬٠٠٠٬٠٠٠.");
        review.checkLength(RECEIPT,120);
        review.checkLength("notes",2000);
        if (review.issues.isEmpty()) {
            review.fill = new FillInput(vehicle,trip,driver,time,type,level == null ? "UNKNOWN" : level,litres,price,
                odometer.longValueExact(),statement.provider(),input.value(RECEIPT),input.value("notes"));
        }
        return review;
    }

    private UUID resource(Scope scope, Review review, String field, String kind, String code, String english, String arabic) {
        if (review.row.value(field) == null) return null;
        try {
            return fuel.resourceByCode(scope,review.row.value(field),kind);
        } catch (ResponseStatusException error) {
            review.add(field,code,english,arabic);
            return null;
        }
    }

    private UUID trip(Scope scope, Review review, UUID vehicle, UUID driver) {
        String reference = review.row.value(TRIP);
        if (reference == null) return null;
        var trip = jdbc.query("""
            SELECT id,reference,vehicle_id,driver_id,helper_id FROM transport_trips
            WHERE tenant_id=? AND branch_id=? AND lower(reference)=lower(?) AND status NOT IN ('DRAFT','CANCELLED')
            """,(rs,row) -> new Trip(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),
                rs.getObject(4,UUID.class),rs.getObject(5,UUID.class)),scope.tenant(),scope.branch(),reference)
            .stream().findFirst().orElse(null);
        if (trip == null) {
            review.add(TRIP,"UNKNOWN_TRIP","Use an eligible trip reference in this branch.","استخدم مرجع رحلة متاحة في هذا الفرع.");
            return null;
        }
        if (vehicle != null && !vehicle.equals(trip.vehicleId())) {
            review.add(TRIP,"TRIP_VEHICLE_MISMATCH","The trip belongs to a different vehicle.","الرحلة مرتبطة بمركبة أخرى.");
        }
        if (driver != null && !driver.equals(trip.driverId()) && !driver.equals(trip.helperId())) {
            review.add(DRIVER,"TRIP_DRIVER_MISMATCH","The driver or helper must be assigned to this trip.",
                "يجب تعيين السائق أو المساعد لهذه الرحلة.");
        }
        return trip.id();
    }

    private static Statement statement(String provider, String reference, String from, String to) {
        if (clean(provider) == null || clean(reference) == null || from == null || to == null) return null;
        try {
            validateText(provider,120,true,"Fuel card provider");
            validateText(reference,120,true,"Statement reference");
            LocalDate start = LocalDate.parse(from);
            LocalDate end = LocalDate.parse(to);
            validatePeriod(start,end);
            return new Statement(provider.strip(),reference.strip(),start,end);
        } catch (DateTimeException | ResponseStatusException failure) {
            return null;
        }
    }

    private static String token(String value) { return value == null ? null : value.toUpperCase(Locale.ROOT); }

    private record Statement(String provider, String reference, LocalDate from, LocalDate to) { }
    private record ReceiptKey(UUID vehicle, String receipt) { }
    private record Batch(Report report, List<ImportRow> inputs) { }

    private static final class Review {
        private final InputRow row;
        private final boolean arabic;
        private final Map<String,Issue> issues = new java.util.LinkedHashMap<>();
        private FillInput fill;
        private OffsetDateTime timestamp;

        private Review(InputRow row, boolean arabic) { this.row = row; this.arabic = arabic; }

        private void add(String field, String code, String english, String arabicText) {
            issues.putIfAbsent(field,row.issue(field,code,arabic ? arabicText : english));
        }

        private void checkLength(String field, int limit) {
            String value = row.value(field);
            if (value != null && value.length() > limit) add(field,"TOO_LONG","Shorten this text.","اختصر هذا النص.");
        }

        private BigDecimal number(String field, Predicate<BigDecimal> valid, String english, String arabicText) {
            String value = row.value(field);
            if (value == null) return null;
            if (value.length() <= 30 && value.matches("-?[0-9]+(\\.[0-9]+)?")) {
                BigDecimal parsed = new BigDecimal(value);
                if (valid.test(parsed)) return parsed;
            }
            add(field,"INVALID_NUMBER",english,arabicText);
            return null;
        }

        private Row result() {
            String summary = row.value(VEHICLE);
            if (fill != null) summary += " · " + fill.litres().toPlainString() + (arabic ? " لتر" : " L");
            return new Row(SHEET,row.row(),row.value(RECEIPT),summary,List.copyOf(issues.values()));
        }
    }
}
