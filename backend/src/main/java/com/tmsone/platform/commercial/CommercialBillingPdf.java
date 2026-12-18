package com.tmsone.platform.commercial;

import static com.tmsone.platform.documents.TmsOnePdf.bodyField;
import static com.tmsone.platform.documents.TmsOnePdf.field;
import static com.tmsone.platform.documents.TmsOnePdf.record;

import com.tmsone.platform.documents.DocumentSource;
import com.tmsone.platform.documents.DocumentType;
import com.tmsone.platform.documents.TmsOnePdf;
import com.tmsone.platform.iam.CurrentUser;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
final class CommercialBillingPdf implements DocumentSource {
    private static final Map<String,String> INVOICE_FIELD_TYPES = Map.ofEntries(
        Map.entry("displayIssueOn","DATE"), Map.entry("serviceOn","DATE"), Map.entry("dueOn","DATE"),
        Map.entry("sourceIssueOn","DATE"), Map.entry("sourceNetAmount","MONEY"), Map.entry("correctedSupplyAmount","MONEY"),
        Map.entry("supplyReduction","MONEY"), Map.entry("taxCredited","MONEY"), Map.entry("netAmount","MONEY"),
        Map.entry("discount","MONEY"), Map.entry("taxAmount","MONEY"), Map.entry("totalAmount","MONEY"));
    private static final Map<String,String> SETTLEMENT_FIELD_TYPES = Map.ofEntries(
        Map.entry("serviceOn","DATE"), Map.entry("paymentDueOn","DATE"), Map.entry("units","NUMBER"),
        Map.entry("unitRate","MONEY"), Map.entry("baseAmount","MONEY"), Map.entry("allowances","MONEY"),
        Map.entry("deductions","MONEY"), Map.entry("netAmount","MONEY"));
    private static final List<Field> INVOICE_FIELDS = invoiceFields(false);
    private static final List<Field> CREDIT_FIELDS = invoiceFields(true);
    private static final List<Field> SETTLEMENT_FIELDS = DocumentSource.catalog(settlementDocument(Map.of(), false),
        SETTLEMENT_FIELD_TYPES, new Field("notes","Settlement notes","ملاحظات التسوية","TEXT"),
        new Field("driverSplitBasis","Driver split basis","أساس توزيع أجر السائق","TEXT"));
    private static final List<TmsOnePdf.BodySection> INVOICE_BODY = invoiceDocument(sampleInvoice(false), false).bodySections();
    private static final List<TmsOnePdf.BodySection> CREDIT_BODY = invoiceDocument(sampleInvoice(true), false).bodySections();
    private static final List<TmsOnePdf.BodySection> SETTLEMENT_BODY = settlementDocument(Map.of(), false).bodySections();
    private final CommercialBillingStore store;
    private final CommercialBillingService billing;
    private final CommercialSettlementService settlements;

    CommercialBillingPdf(CommercialBillingStore store, CommercialBillingService billing, CommercialSettlementService settlements) {
        this.store = store;
        this.billing = billing;
        this.settlements = settlements;
    }

    @Override public Set<DocumentType> types() { return Set.of(DocumentType.INVOICE, DocumentType.CREDIT_NOTE, DocumentType.SETTLEMENT); }

    @Override
    public List<Field> fields(DocumentType type) {
        return switch (type) {
            case INVOICE -> INVOICE_FIELDS;
            case CREDIT_NOTE -> CREDIT_FIELDS;
            case SETTLEMENT -> SETTLEMENT_FIELDS;
            default -> throw new IllegalArgumentException("Unsupported commercial document type");
        };
    }

    @Override
    public List<TmsOnePdf.BodySection> bodySections(DocumentType type) {
        return switch (type) {
            case INVOICE -> INVOICE_BODY;
            case CREDIT_NOTE -> CREDIT_BODY;
            case SETTLEMENT -> SETTLEMENT_BODY;
            default -> throw new IllegalArgumentException("Unsupported commercial document type");
        };
    }

    @Override
    public List<RecordChoice> records(CurrentUser user, UUID tenant, UUID branch, DocumentType type, String search) {
        var scope = store.scope(user, tenant, branch, "export");
        String term = DocumentSource.searchTerm(search);
        if (type == DocumentType.SETTLEMENT) {
            return DocumentSource.choices(store.rows(scope, """
                SELECT id,reference,payee_name AS description FROM commercial_settlements
                WHERE tenant_id=:tenant AND branch_id=:branch
                  AND strpos(lower(concat_ws(' ',reference,payee_name)),lower(:term))>0
                ORDER BY created_at DESC,reference DESC LIMIT 60
                """, "term", term));
        }
        return DocumentSource.choices(store.rows(scope, """
            SELECT id,reference,customer_name AS description FROM commercial_invoices
            WHERE tenant_id=:tenant AND branch_id=:branch AND document_type=:kind
              AND strpos(lower(concat_ws(' ',reference,customer_name)),lower(:term))>0
            ORDER BY created_at DESC,reference DESC LIMIT 60
            """, "term", term, "kind", type == DocumentType.CREDIT_NOTE ? "CREDIT" : "INVOICE"));
    }

    @Override
    public PrintRecord read(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID id, boolean arabic) {
        var scope = store.scope(user, tenant, branch, "export");
        if (type == DocumentType.SETTLEMENT) {
            var details = settlements.details(scope, id);
            var values = record(details, "settlement");
            return new PrintRecord(settlementDocument(details, arabic), values, null, filename(values));
        }
        var result = invoiceRecord(billing.details(scope, id), arabic);
        if (invoiceType(result) != type) throw new ResponseStatusException(HttpStatus.NOT_FOUND,
            "No document of the selected type matches this reference");
        return result;
    }

    static PrintRecord invoiceRecord(Map<String,Object> details, boolean arabic) {
        var values = record(details, "invoice");
        return new PrintRecord(invoiceDocument(details, arabic), values, (UUID) values.get("customerId"), filename(values));
    }

    static DocumentType invoiceType(PrintRecord record) {
        return "CREDIT".equals(record.values().get("documentType")) ? DocumentType.CREDIT_NOTE : DocumentType.INVOICE;
    }

    private static String filename(Map<String,Object> values) {
        return "tmsOne.ai-" + values.get("reference") + ".pdf";
    }

    private static Map<String,Object> sampleInvoice(boolean credit) {
        return Map.of("invoice", Map.of("status", "ISSUED", "documentType", credit ? "CREDIT" : "INVOICE",
            "documentRegime","CONFIGURED_TAX","netAmount", BigDecimal.ZERO, "taxAmount", BigDecimal.ZERO),
            "taxComponents", List.of(new InvoiceTax.Component("TAX","Tax", "الضريبة", BigDecimal.ZERO, BigDecimal.ZERO)));
    }

    private static List<Field> invoiceFields(boolean credit) {
        var document = invoiceDocument(sampleInvoice(credit), false);
        return DocumentSource.catalog(document, INVOICE_FIELD_TYPES,
            new Field("status","Document status","حالة المستند","TEXT"),
            new Field("taxRate","Default tax percentage","نسبة الضريبة الافتراضية","NUMBER"),
            credit ? new Field("notes","Reason for credit","سبب إصدار الإشعار الدائن","TEXT")
                : new Field("notes","Document notes","ملاحظات المستند","TEXT"));
    }

    static TmsOnePdf.Document invoiceDocument(Map<String,Object> details, boolean arabic) {
        var invoice = new java.util.LinkedHashMap<>(record(details, "invoice"));
        boolean credit = "CREDIT".equals(invoice.get("documentType"));
        boolean vat = "UAE_VAT".equals(invoice.get("documentRegime"));
        boolean configured = "CONFIGURED_TAX".equals(invoice.get("documentRegime"));
        boolean legacy = "LEGACY".equals(invoice.get("documentRegime"));
        boolean issued = "ISSUED".equals(invoice.get("status"));
        String title = credit ? (vat ? "Tax Credit Note" : "Credit note") : (vat ? "Tax Invoice" : "Customer invoice");
        String titleAr = credit ? (vat ? "إشعار دائن ضريبي" : "إشعار دائن") : (vat ? "فاتورة ضريبية" : "فاتورة العميل");
        if (!issued) {
            title += " · Unissued";
            titleAr += " · غير صادرة";
        }
        invoice.put("displayIssueOn", invoice.get("taxIssueOn") == null ? invoice.get("invoiceOn") : invoice.get("taxIssueOn"));
        var lines = new java.util.ArrayList<Map<String,Object>>();
        var discount = java.math.BigDecimal.ZERO;
        for (var original : TmsOnePdf.records(details,"lines")) {
            var line = new java.util.LinkedHashMap<>(original);
            var expected = (java.math.BigDecimal) line.get("expectedAmount");
            var net = (java.math.BigDecimal) line.get("netAmount");
            var tax = (java.math.BigDecimal) line.get("taxAmount");
            var reduction = credit ? java.math.BigDecimal.ZERO : expected.subtract(net).max(java.math.BigDecimal.ZERO);
            discount = discount.add(reduction);
            line.put("discount",reduction);
            line.put("vatPercent",line.getOrDefault("taxRate",invoice.get("taxRate")));
            line.put("gross",net.add(tax));
            lines.add(line);
        }
        invoice.put("discount", discount);
        var document = TmsOnePdf.document(arabic, true, title, titleAr, invoice.get("reference"))
            .bodyDetails("invoiceDetails", "Invoice details", "بيانات الفاتورة", invoice,
                bodyField("sellerName", "Seller", "البائع", true, true),
                bodyField("customerName", "Customer", "العميل", true, true),
                bodyField("sellerAddress", "Seller address", "عنوان البائع", true, true),
                bodyField("customerAddress", "Customer address", "عنوان العميل", true, true),
                bodyField("sellerTaxId", vat ? "Seller TRN" : "Seller tax ID", "رقم التسجيل الضريبي للبائع", true, true),
                bodyField("customerTaxId", vat ? "Customer TRN" : "Customer tax ID", "رقم التسجيل الضريبي للعميل", true, true),
                bodyField("displayIssueOn", issued ? "Issue date" : "Draft date", issued ? "تاريخ الإصدار" : "تاريخ المسودة", true, true),
                bodyField("currency", "Currency", "العملة", true, true),
                bodyField("purchaseReference", "Purchase reference", "مرجع الشراء"),
                bodyField("serviceOn", "Supply date", "تاريخ التوريد", true, true),
                bodyField("status", "Document status", "حالة المستند", false, false));
        if (legacy) {
            document.note("Archived document", "مستند مؤرشف", arabic
                ? "تعكس النسخة البيانات المحفوظة عند الإصدار."
                : "This copy reflects the information saved at the time of issue.");
        }
        if (credit) {
            invoice.put("correctedSupplyAmount", java.math.BigDecimal.ZERO);
            invoice.put("taxCredited", ((java.math.BigDecimal) invoice.get("taxAmount")).abs());
            invoice.put("supplyReduction", ((java.math.BigDecimal) invoice.get("netAmount")).abs());
            document.facts(invoice, field("sourceReference", "Original invoice", "الفاتورة الأصلية"),
                field("sourceIssueOn", "Original invoice date", "تاريخ الفاتورة الأصلية"),
                field("sourceNetAmount", "Original supply value", "قيمة التوريد الأصلية"),
                field("correctedSupplyAmount", "Corrected supply value", "قيمة التوريد المصححة"),
                field("supplyReduction", "Reduction in supply value", "الفرق في قيمة التوريد"),
                field("taxCredited", vat ? "VAT credited on the difference" : "Tax credited", "الضريبة الدائنة"))
                .note("Reason for credit", "سبب إصدار الإشعار الدائن", invoice.get("notes"));
        } else {
            document.facts(invoice, field("dueOn", "Payment due", "تاريخ استحقاق الدفع"));
        }
        for (var line : lines) {
            line.put("supply", line.get("orderReference") + " · " + line.get("tripReference") + " · " + line.get("serviceOn"));
        }
        document.bodyRecords("invoiceLines", "Supplies and charges", "التوريدات والرسوم", lines,
                bodyField("supply", "Order / trip / supply date", "الطلب / الرحلة / تاريخ التوريد", true, true),
                bodyField("description", "Description", "الوصف", true, true),
                bodyField("quantity", "Quantity", "الكمية", true, true),
                bodyField("unitPrice", "Unit price", "سعر الوحدة", true, true),
                bodyField("discount", "Discount", "الخصم", true, true),
                bodyField("netAmount", "Net amount", "الصافي", true, true),
                bodyField("vatPercent", vat ? "VAT %" : "Tax %", "نسبة الضريبة", true, true),
                bodyField("taxAmount", "Tax amount", "قيمة الضريبة", true, true),
                bodyField("gross", "Gross amount", "الإجمالي"),
                bodyField("tripReference", "Trip reference", "مرجع الرحلة", false, false),
                bodyField("orderReference", "Order reference", "مرجع الطلب", false, false));
        if (configured || lines.stream().anyMatch(line -> line.get("taxCategoryCode") != null)) {
            if (details.get("taxComponents") instanceof List<?> components && !components.isEmpty()) {
                var taxRows = components.stream().map(InvoiceTax.Component.class::cast).map(item -> Map.<String,Object>of(
                    "name", arabic && item.nameAr()!=null && !item.nameAr().isBlank() ? item.nameAr() : item.name(),
                    "code",item.code(),"rate",item.rate().toPlainString(),"amount",item.amount())).toList();
                document.bodyRecords("taxComponents", "Tax breakdown", "تفصيل الضريبة", taxRows,
                    bodyField("name","Tax component","عنصر الضريبة",true,true),
                    bodyField("code","Code","الرمز",true,true),
                    bodyField("rate","Rate %","النسبة ٪",true,true),
                    bodyField("amount","Amount","المبلغ",true,true));
            }
        }
        if (!credit) document.note("Document notes", "ملاحظات المستند", invoice.get("notes"));
        return document.facts(invoice, field("netAmount", "Net subtotal", "صافي المجموع الفرعي"),
            field("discount", "Total discount", "إجمالي الخصم"), field("taxAmount", "Total tax", "إجمالي الضريبة"),
            field("totalAmount", "Gross total", "الإجمالي شامل الضريبة"));
    }
    private static TmsOnePdf.Document settlementDocument(Map<String,Object> details, boolean arabic) {
        var settlement = record(details, "settlement");
        return TmsOnePdf.document(arabic, false, "Transport settlement", "تسوية النقل", settlement.get("reference"))
            .bodyDetails("settlementDetails", "Settlement details", "بيانات التسوية", settlement,
                bodyField("payeeName", "Payee", "المستفيد", true, true), bodyField("payeeType", "Payee type", "نوع المستفيد"),
                bodyField("tripReference", "Trip", "الرحلة", true, true), bodyField("vehicleCode", "Vehicle", "المركبة"),
                  bodyField("shipmentReference", "Shipment", "الشحنة"), bodyField("mainLegMode", "Main leg mode", "وسيلة نقل المرحلة الرئيسية"),
                  bodyField("bookingReference", "Booking reference", "مرجع الحجز"),
                bodyField("status", "Status", "الحالة"), bodyField("currency", "Currency", "العملة", true, true),
                bodyField("serviceOn", "Service date", "تاريخ الخدمة"), bodyField("paymentDueOn", "Due date", "تاريخ الاستحقاق"),
                bodyField("settlementCycle", "Settlement cycle", "دورة التسوية"), bodyField("payBasis", "Pay basis", "أساس الدفع"),
                bodyField("units", "Units", "الوحدات"), bodyField("unitRate", "Unit rate", "سعر الوحدة"),
                bodyField("baseAmount", "Base amount", "المبلغ الأساسي"), bodyField("allowances", "Allowances", "البدلات"),
                bodyField("deductions", "Deductions", "الخصومات"), bodyField("netAmount", "Net payable", "صافي المستحق", true, true),
                bodyField("sourceReference", "Source reference", "المرجع المصدر"),
                bodyField("paymentReference", "Payment reference", "مرجع الدفع"),
                bodyField("exportReference", "Export reference", "مرجع التصدير"))
            .note("Settlement notes", "ملاحظات التسوية", settlement.get("notes"))
            .note("Driver split basis", "أساس توزيع أجر السائق", settlement.get("driverSplitBasis"))
            .note("Authorized carrier recovery", "الاسترداد المعتمد للناقل", settlement.get("carrierRecoveryId"))
            .bodyRecords("assignmentEvidence", "Assignment evidence", "أدلة التعيين", TmsOnePdf.records(details, "assignmentEvidence"),
                bodyField("role", "Assignment", "التعيين"), bodyField("vehicleCode", "Vehicle", "المركبة"),
                bodyField("assignedFrom", "From", "من"), bodyField("assignedUntil", "Until", "إلى"),
                bodyField("reason", "Reason", "السبب"))
            .bodyRecords("settlementHistory", "Settlement history", "سجل التسوية", TmsOnePdf.records(details, "events"),
                bodyField("occurredAt", "Recorded", "الوقت"), bodyField("action", "Action", "الإجراء"),
                bodyField("actor", "User", "المستخدم"), bodyField("notes", "Notes", "الملاحظات"));
    }
}
