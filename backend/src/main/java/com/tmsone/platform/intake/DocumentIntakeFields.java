package com.tmsone.platform.intake;

import com.tmsone.platform.intake.DocumentIntakeExtract.Line;
import com.tmsone.platform.intake.DocumentIntakeExtract.Pages;
import java.text.Normalizer;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class DocumentIntakeFields {
    private DocumentIntakeFields() {}

    enum Kind { ORDER, DELIVERY_NOTE, CARRIER_INVOICE }
    record Field(String key,String value,Integer confidence,Integer page,String method,String evidence,boolean conflicting) {}
    record Extraction(List<Field> fields,int unreadPages) {}
    private record Definition(String key,List<String> aliases) {}

    private static final List<Definition> ORDER = List.of(
        aliases("customerCode","customer code","رمز العميل","كود العميل"),
        aliases("customerName","ordering customer","ordering party name","ordering party","customer name","اسم العميل","الجهة الطالبة"),
        aliases("customerAddress","ordering party address","customer address","billing address","عنوان العميل","عنوان الفوترة"),
        aliases("customerEmail","ordering party email","customer email","البريد الإلكتروني للعميل","بريد العميل"),
        aliases("customerPhone","ordering party phone","customer phone","هاتف العميل","رقم هاتف العميل"),
        aliases("customerTaxRegistration","ordering party trn","customer trn","customer tax registration","customer vat number","الرقم الضريبي للعميل"),
        aliases("reference","customer reference","order number","order no.","purchase order","مرجع العميل","رقم الطلب","رقم أمر الشراء"),
        aliases("pickup","pickup location","pickup","مكان الاستلام","موقع الاستلام"),
        aliases("pickupAddress","pickup address","loading address","عنوان الاستلام","عنوان التحميل"),
        aliases("delivery","delivery location","destination","موقع التسليم","مكان التسليم","الوجهة"),
        aliases("deliveryAddress","delivery address","unloading address","عنوان التسليم","عنوان التفريغ"),
        aliases("pickupAt","pickup appointment","pickup date and time","pickup time","موعد الاستلام","وقت الاستلام"),
        aliases("deliveryAt","delivery appointment","delivery deadline","delivery date and time","موعد التسليم","وقت التسليم"),
        aliases("cargo","cargo description","goods description","cargo","وصف البضاعة","وصف الحمولة","البضاعة"),
        aliases("quantity","quantity","qty","الكمية"),
        aliases("unit","unit of measure","unit","الوحدة","وحدة القياس"),
        aliases("weight","weight (tonnes)","weight tonnes","weight (t)","الوزن بالطن","الوزن (طن)"),
        aliases("equipment","equipment type","equipment","نوع المعدات","المعدات"),
        aliases("service","service type","service","نوع الخدمة","الخدمة"),
        aliases("rate","transport rate","freight rate","rate","سعر النقل","الأجرة","السعر"),
        aliases("instructions","instructions","notes","التعليمات","ملاحظات")
    );
    private static final List<Definition> DELIVERY = List.of(
        aliases("reference","delivery note number","delivery note no.","delivery note","رقم إشعار التسليم","رقم إذن التسليم","رقم سند التسليم"),
        aliases("orderReference","order reference","order number","order no.","مرجع الطلب","رقم الطلب"),
        aliases("delivery","delivery location","destination","delivery site","موقع التسليم","مكان التسليم","الوجهة"),
        aliases("deliveryAddress","delivery address","unloading address","ship to address","عنوان التسليم","عنوان التفريغ"),
        aliases("receiver","received by","receiver","recipient","تم الاستلام بواسطة","المستلم","اسم المستلم"),
        aliases("deliveredAt","delivered at","delivery date and time","delivery date","وقت التسليم","تاريخ التسليم"),
        aliases("quantity","delivered quantity","quantity","qty","الكمية المسلمة","الكمية"),
        aliases("instructions","instructions","notes","التعليمات","ملاحظات")
    );
    private static final List<Definition> INVOICE = List.of(
        aliases("reference","invoice number","invoice no.","invoice reference","رقم الفاتورة","مرجع الفاتورة"),
        aliases("tripReference","trip reference","trip number","trip no.","مرجع الرحلة","رقم الرحلة"),
        aliases("shipmentReference","shipment reference","shipment number","مرجع الشحنة","رقم الشحنة"),
        aliases("bookingReference","booking reference","waybill number","bill of lading number","مرجع الحجز","رقم بوليصة الشحن"),
        aliases("carrier","carrier name","supplier name","carrier","supplier","اسم الناقل","اسم المورد","الناقل","المورد"),
        aliases("carrierCode","carrier code","supplier code","رمز الناقل","رمز المورد"),
        aliases("carrierContactName","carrier contact","carrier contact name","supplier contact name","اسم جهة اتصال الناقل","اسم جهة اتصال المورد"),
        aliases("carrierEmail","carrier email","supplier email","البريد الإلكتروني للناقل","البريد الإلكتروني للمورد"),
        aliases("carrierPhone","carrier phone","supplier phone","هاتف الناقل","هاتف المورد"),
        aliases("currency","currency","العملة"),
        aliases("baseAmount","base freight","base amount","base rate","linehaul charge","freight charge","أجرة النقل الأساسية","أجرة النقل","المبلغ الأساسي","الأجرة الأساسية"),
        aliases("fuelAmount","fuel surcharge amount","fuel surcharge","fuel charge","رسوم الوقود","بدل الوقود","رسوم الوقود الإضافية"),
        aliases("netAmount","amount excluding vat","total excluding vat","net amount","subtotal","المبلغ قبل الضريبة","الإجمالي قبل الضريبة","صافي المبلغ","المجموع الفرعي"),
        aliases("invoiceDate","invoice date","تاريخ الفاتورة"),
        aliases("instructions","instructions","notes","التعليمات","ملاحظات")
    );

    static List<String> keys(Kind kind) {
        return definitions(kind).stream().map(Definition::key).toList();
    }

    static Extraction extract(Kind kind,Pages pages,ZoneId branchZone,String branchCurrency) {
        var layout = kind == Kind.ORDER
            ? IntakeOrderLayout.suggestions(pages.layout(),branchZone,branchCurrency)
            : List.<Field>of();
        var fields = new ArrayList<>(definitions(kind).stream().map(field -> match(field,pages.lines(),layout)).toList());
        if (kind == Kind.ORDER) useAddressAsLocation(fields,"pickup","pickupAddress");
        if (kind == Kind.ORDER || kind == Kind.DELIVERY_NOTE) {
            useAddressAsLocation(fields,"delivery","deliveryAddress");
        }
        return new Extraction(fields,pages.unreadPages());
    }

    private static void useAddressAsLocation(List<Field> fields,String locationKey,String addressKey) {
        Field address = fields.stream().filter(field -> addressKey.equals(field.key())).findFirst().orElseThrow();
        if (address.value() == null) return;
        for (int i=0; i<fields.size(); i++) {
            Field field = fields.get(i);
            if (locationKey.equals(field.key()) && field.value() == null) {
                fields.set(i,new Field(locationKey,address.value(),address.confidence(),address.page(),address.method(),
                    address.evidence(),address.conflicting()));
                return;
            }
        }
    }

    private static Field match(Definition definition,List<Line> lines,List<Field> layout) {
        Map<String,Field> candidates = new LinkedHashMap<>();
        for (String label : definition.aliases()) {
            Pattern pattern = Pattern.compile("^" + Pattern.quote(label)
                + "\\s*[:=：]\\s*(.+)$",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
            for (Line evidence : lines) {
                var result = pattern.matcher(evidence.text());
                if (!result.matches()) continue;
                String value = result.group(1).strip();
                if (value.isBlank() || value.length()>500) continue;
                int confidence = "OCR".equals(evidence.method()) ? Math.min(89,evidence.confidence()) : 95;
                String normalized = normalize(value);
                var previous = candidates.get(normalized);
                if (previous == null || previous.confidence() < confidence) {
                    candidates.put(normalized,new Field(definition.key(),value,confidence,evidence.page(),
                        evidence.method(),evidence.text(),false));
                }
            }
        }
        for (Field candidate : layout) {
            if (definition.key().equals(candidate.key())) candidates.putIfAbsent(normalize(candidate.value()),candidate);
        }
        var best = candidates.values().stream().max(Comparator.comparing(Field::confidence)).orElse(null);
        if (best == null) return new Field(definition.key(),null,null,null,null,null,false);
        if (candidates.size() == 1) return best;
        return new Field(best.key(),best.value(),Math.min(50,best.confidence()),best.page(),best.method(),best.evidence(),true);
    }

    static String normalize(String value) {
        return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .replaceAll("\\s+"," ").strip();
    }

    static String digits(String value) {
        var ascii = new StringBuilder(value.length());
        value.codePoints().forEach(code -> {
            int digit = Character.digit(code,10);
            if (digit >= 0) ascii.append((char)('0'+digit));
            else ascii.appendCodePoint(code);
        });
        return ascii.toString().replace('٫','.').replace("٬","");
    }

    private static Definition aliases(String key,String... values) {
        return new Definition(key,Arrays.stream(values).map(DocumentIntakeFields::normalize).toList());
    }

    private static List<Definition> definitions(Kind kind) {
        return switch (kind) {
            case ORDER -> ORDER;
            case DELIVERY_NOTE -> DELIVERY;
            case CARRIER_INVOICE -> INVOICE;
        };
    }
}
