package com.tmsone.platform.projects;

import java.util.Map;

final class ProjectProfitabilityExportLabels {
    private record Label(String english, String arabic) { }

    private static final Map<String,Label> STATUSES = Map.of(
        "DRAFT", new Label("Draft","مسودة"),
        "APPROVED", new Label("Approved","معتمد"),
        "ISSUED", new Label("Issued","صادر"),
        "VOID", new Label("Voided","ملغى"),
        "SETTLED", new Label("Settled","تمت التسوية")
    );

    private static final Map<String,Label> DOCUMENT_TYPES = Map.of(
        "INVOICE", new Label("Invoice","فاتورة"),
        "CREDIT", new Label("Credit note","إشعار دائن")
    );

    private static final Map<String,Label> SOURCES = Map.ofEntries(
        Map.entry("FUEL_FILL",new Label("Fuel fill","تعبئة الوقود")),
        Map.entry("WORKSHOP_LABOUR",new Label("Workshop labour","عمالة الورشة")),
        Map.entry("WORKSHOP_EXPENSE",new Label("Workshop expense","مصروف الورشة")),
        Map.entry("PART_ISSUE",new Label("Parts issue","صرف قطع الغيار")),
        Map.entry("PART_RETURN",new Label("Parts return","إرجاع قطع الغيار")),
        Map.entry("TYRE_PURCHASE",new Label("Tyre purchase","شراء إطار")),
        Map.entry("TYRE_RETREAD",new Label("Retread receipt","استلام إطار مجدد")),
        Map.entry("MANUAL_ASSET_COST",new Label("Asset expense","مصروف أصل")),
        Map.entry("SETTLEMENT",new Label("Approved settlement","تسوية معتمدة")),
        Map.entry("MANUAL_COST",new Label("Manual cost","تكلفة يدوية")),
        Map.entry("MANUAL_REVERSAL",new Label("Cost reversal","عكس تكلفة"))
    );

    private static final Map<String,Label> CATEGORIES = Map.ofEntries(
        Map.entry("FUEL",new Label("Fuel","الوقود")),
        Map.entry("DRIVER",new Label("Driver wages and allowances","أجور وبدلات السائق")),
        Map.entry("MAINTENANCE",new Label("Maintenance and repairs","الصيانة والإصلاحات")),
        Map.entry("PARTS",new Label("Spare parts","قطع الغيار")),
        Map.entry("LABOUR",new Label("Workshop labour","عمالة الورشة")),
        Map.entry("TYRES",new Label("Tyres","الإطارات")),
        Map.entry("TOLLS",new Label("Road tolls","رسوم الطرق")),
        Map.entry("SUBCONTRACTOR",new Label("Subcontractor","المقاول من الباطن")),
        Map.entry("LOADING",new Label("Loading","التحميل")),
        Map.entry("UNLOADING",new Label("Unloading","التفريغ")),
        Map.entry("INSURANCE",new Label("Insurance","التأمين")),
        Map.entry("LEASE_DEPRECIATION",new Label("Lease / depreciation","الإيجار / الإهلاك")),
        Map.entry("OWNERSHIP",new Label("Other ownership costs","تكاليف ملكية أخرى")),
        Map.entry("OTHER",new Label("Other operating costs","تكاليف تشغيلية أخرى"))
    );

    private ProjectProfitabilityExportLabels() { }

    static String text(boolean ar, String english, String arabic) {
        return ar ? arabic : english;
    }

    static String status(String value, boolean ar) {
        return label(STATUSES,value,ar);
    }

    static String documentType(String value, boolean ar) {
        return label(DOCUMENT_TYPES,value,ar);
    }

    static String sourceType(String value, boolean ar) {
        return label(SOURCES,value,ar);
    }

    static String category(String value, boolean ar) {
        return label(CATEGORIES,value,ar);
    }

    static String revenueNote(boolean ar) {
        return text(ar,"Issued net revenue includes issued credit notes and excludes tax.",
            "يشمل صافي الإيراد الصادر الإشعارات الدائنة الصادرة ويستبعد الضريبة.");
    }

    static String costNote(boolean ar) {
        return text(ar,"Posted costs use current trip allocations, including the project share of shared trips. They exclude estimates and vehicle-only costs.",
            "تعتمد التكاليف المسجلة على التوزيع الحالي للرحلات، بما في ذلك حصة المشروع من الرحلات المشتركة، وتستبعد التقديرات وتكاليف المركبات فقط.");
    }

    static String settlementNote(boolean ar) {
        return text(ar,"Driver settlement amounts are shown in full. See posted costs for the share allocated to the project.",
            "تُعرض مبالغ تسويات السائقين كاملة. راجع التكاليف المسجلة للاطلاع على الحصة الموزعة على المشروع.");
    }

    private static String label(Map<String,Label> values, String value, boolean ar) {
        if (value==null) return "";
        var label = values.get(value);
        return label==null ? value.replace('_',' ') : text(ar,label.english(),label.arabic());
    }
}
