package com.tmsone.platform.projects;

import static com.tmsone.platform.projects.ProjectProfitabilityExportLabels.*;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import com.tmsone.platform.analytics.AnalyticsWorkbook.Heading;
import com.tmsone.platform.analytics.AnalyticsWorkbook.Sheet;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

final class ProjectProfitabilityWorkbook {
    private static final Heading CURRENCY = new Heading("Currency","العملة",13);
    private static final Heading STATUS = new Heading("Status","الحالة",18);
    private static final Heading TRIP = new Heading("Trip","الرحلة",16);

    private ProjectProfitabilityWorkbook() { }

    static byte[] render(String projectReference, ProjectProfitability.Report report, boolean ar) {
        var totals = report.totals();
        var margin = totals.marginPercent()==null ? null : totals.marginPercent().movePointLeft(2);
        var summary = new Sheet("Project P&L","أرباح وخسائر المشروع",List.of(
            new Heading("Project","المشروع",18),CURRENCY,
            moneyColumn("Issued net revenue","صافي الإيراد الصادر",24),
            moneyColumn("Posted costs","التكاليف المسجلة",21),
            moneyColumn("Contribution","المساهمة",20),
            new Heading("Margin","الهامش",16,"PERCENT")
        ),List.of(Arrays.asList(projectReference,report.currency(),money(totals.issuedRevenue()),money(totals.postedCost()),
            money(totals.contribution()),money(margin))),false,List.of(revenueNote(ar),costNote(ar),settlementNote(ar)));

        var invoices = new Sheet("Invoices and Credits","الفواتير والإشعارات الدائنة",List.of(
            new Heading("Document","المستند",20),
            new Heading("Document type","نوع المستند",20),
            new Heading("Project orders","طلبات المشروع",39),
            new Heading("Document date","تاريخ المستند",19,"DATE"),STATUS,CURRENCY,
            moneyColumn("Project net","صافي حصة المشروع",23),
            moneyColumn("Document total","إجمالي المستند",23)
        ),report.invoices().stream().map(invoice -> List.of(invoice.reference(),documentType(invoice.documentType(),ar),
            String.join(", ",invoice.orderReferences()),invoice.invoiceDate().toString(),status(invoice.status(),ar),
            invoice.currency(),money(invoice.projectNetAmount()),money(invoice.totalAmount()))).toList(),true,List.of());

        var settlements = new Sheet("Driver Settlements","تسويات السائقين",List.of(
            new Heading("Settlement","التسوية",20),TRIP,new Heading("Driver","السائق",37),
            new Heading("Service date","تاريخ الخدمة",19,"DATE"),STATUS,CURRENCY,
            moneyColumn("Net payable","صافي المستحق",20),
            new Heading("Payment reference","مرجع السداد",32)
        ),report.settlements().stream().map(settlement -> Arrays.asList(settlement.reference(),settlement.tripReference(),
            settlement.payeeName(),settlement.serviceOn().toString(),status(settlement.status(),ar),settlement.currency(),
            money(settlement.netAmount()),settlement.paymentReference())).toList(),true,List.of());

        var costs = new Sheet("Posted Costs","التكاليف المسجلة",List.of(
            new Heading("Source reference","مرجع المصدر",22),
            new Heading("Source type","نوع المصدر",25),
            new Heading("Cost category","فئة التكلفة",33),TRIP,
            new Heading("Incurred date","تاريخ التكلفة",19,"DATE"),CURRENCY,
            moneyColumn("Project share","حصة المشروع",22),
            moneyColumn("Trip allocation","مخصص الرحلة",22)
        ),report.costs().stream().map(cost -> Arrays.asList(cost.reference(),sourceType(cost.sourceType(),ar),
            category(cost.category(),ar),cost.tripReference(),cost.incurredOn().toString(),report.currency(),
            money(cost.amount()),money(cost.tripAmount()))).toList(),true,List.of());

        var output = new ByteArrayOutputStream();
        AnalyticsWorkbook.writeSheets(output,List.of(summary,invoices,settlements,costs),ar);
        return output.toByteArray();
    }

    private static Heading moneyColumn(String english, String arabic, int width) {
        return new Heading(english,arabic,width,"MONEY");
    }

    private static String money(BigDecimal amount) {
        return amount==null ? null : amount.toPlainString();
    }
}
