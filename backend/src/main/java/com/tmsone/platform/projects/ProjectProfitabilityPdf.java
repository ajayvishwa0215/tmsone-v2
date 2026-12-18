package com.tmsone.platform.projects;

import static com.tmsone.platform.documents.TmsOnePdf.field;
import static com.tmsone.platform.projects.ProjectProfitabilityExportLabels.*;

import com.tmsone.platform.documents.TmsOnePdf;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.ResponseEntity;

final class ProjectProfitabilityPdf {
    private ProjectProfitabilityPdf() { }

    static ResponseEntity<byte[]> render(String projectReference, ProjectProfitability.Report report, boolean rtl) {
        String currency = report.currency();
        var totals = report.totals();
        var numbers = NumberFormat.getNumberInstance(rtl ? Locale.forLanguageTag("ar-u-nu-arab") : Locale.UK);
        numbers.setMinimumFractionDigits(2);
        numbers.setMaximumFractionDigits(2);
        String margin = totals.marginPercent() == null ? "-" : totals.marginPercent().toPlainString() + "%";
        var document = TmsOnePdf.report(rtl,"Project profit and loss","أرباح وخسائر المشروع",projectReference)
            .facts(Map.of(
                "revenue",money(numbers,currency,totals.issuedRevenue()),
                "posted",money(numbers,currency,totals.postedCost()),
                "contribution",money(numbers,currency,totals.contribution()),
                "margin",margin),
                field("revenue", "Issued net revenue", "صافي الإيراد الصادر"),
                field("posted", "Posted costs", "التكاليف المسجلة"),
                field("contribution", "Contribution", "المساهمة"),
                field("margin", "Margin", "الهامش"))
            .note("Linked invoices and credit notes", "الفواتير والإشعارات الدائنة المرتبطة", revenueNote(rtl))
            .table(List.of(
                text(rtl,"Document","المستند"), text(rtl,"Type","النوع"), text(rtl,"Project orders","طلبات المشروع"),
                text(rtl,"Document date","تاريخ المستند"), text(rtl,"Status","الحالة"),
                text(rtl,"Project net","صافي حصة المشروع"), text(rtl,"Document total","إجمالي المستند")),
                report.invoices().stream().map(invoice -> List.of(
                    invoice.reference(),documentType(invoice.documentType(),rtl),String.join(", ",invoice.orderReferences()),
                    invoice.invoiceDate(),status(invoice.status(),rtl),money(numbers,invoice.currency(),invoice.projectNetAmount()),
                    money(numbers,invoice.currency(),invoice.totalAmount()))).toList())
            .note("Driver settlements", "تسويات السائقين", settlementNote(rtl))
            .table(List.of(
                text(rtl,"Settlement","التسوية"), text(rtl,"Trip","الرحلة"), text(rtl,"Driver","السائق"),
                text(rtl,"Service date","تاريخ الخدمة"), text(rtl,"Status","الحالة"), text(rtl,"Net payable","صافي المستحق"),
                text(rtl,"Payment reference","مرجع السداد")),
                report.settlements().stream().map(settlement -> List.of(
                    settlement.reference(),settlement.tripReference(),settlement.payeeName(),settlement.serviceOn(),
                    status(settlement.status(),rtl),money(numbers,settlement.currency(),settlement.netAmount()),
                    orDash(settlement.paymentReference()))).toList())
            .note("Posted costs", "التكاليف المسجلة", costNote(rtl))
            .table(List.of(
                text(rtl,"Source reference","مرجع المصدر"), text(rtl,"Source type","نوع المصدر"), text(rtl,"Cost category","فئة التكلفة"),
                text(rtl,"Trip","الرحلة"), text(rtl,"Incurred date","تاريخ التكلفة"), text(rtl,"Project share","حصة المشروع"),
                text(rtl,"Trip allocation","مخصص الرحلة")),
                report.costs().stream().map(cost -> List.of(
                    orDash(cost.reference()),sourceType(cost.sourceType(),rtl),category(cost.category(),rtl),cost.tripReference(),
                    cost.incurredOn(),money(numbers,currency,cost.amount()),money(numbers,currency,cost.tripAmount()))).toList());
        return document.download("tmsOne.ai-project-pnl-" + projectReference + (rtl ? "-ar.pdf" : "-en.pdf"));
    }

    private static String money(NumberFormat numbers, String currency, BigDecimal amount) {
        return currency + " " + numbers.format(amount);
    }

    private static String orDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
