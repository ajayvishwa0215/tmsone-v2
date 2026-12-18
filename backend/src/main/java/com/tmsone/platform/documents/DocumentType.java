package com.tmsone.platform.documents;

import java.util.UUID;

public enum DocumentType {
    TRIP_SHEET("Trip sheet", "ورقة الرحلة", true, "991a24c8-6945-3b4b-bde5-4b91853e35b9"),
    INVOICE("Customer invoice", "فاتورة العميل", true, "ea5dc325-f048-384a-8362-d37ea150f962"),
    CREDIT_NOTE("Credit note", "الإشعار الدائن", true, "ca0c7797-fed8-35cb-9d91-12f2a124b11a"),
    SETTLEMENT("Driver or carrier settlement", "تسوية السائق أو الناقل", false, "626bd6fe-0e1f-3e8f-b055-e0d0acaf7af8"),
    JOB_CARD("Workshop job card", "بطاقة عمل الورشة", false, "67ffc9b1-6960-31f7-b9a4-88025353764e"),
    GOODS_RECEIPT("Goods receipt note", "إشعار استلام البضائع", false, "8f167809-99df-3b96-bd49-eef4ad5c9e41"),
    PURCHASE_REQUEST("Purchase request", "طلب الشراء", false, "3a1fb15d-1f86-3e9d-97f4-c9ad9f7e8b75"),
    PURCHASE_ORDER("Purchase order", "أمر الشراء", false, "ba978c4c-7268-328c-ab0e-50851c343b0b"),
    CARRIER_AWARD("Carrier award confirmation", "تأكيد ترسية الناقل", false, "3cb4aac2-a34e-378f-9b2c-123bd5d51ae5");

    private final String en;
    private final String ar;
    private final boolean customerScoped;
    // Tenant print defaults and links store this ID independently of the product name.
    private final UUID masterTemplateId;

    DocumentType(String en, String ar, boolean customerScoped, String masterTemplateId) {
        this.en = en;
        this.ar = ar;
        this.customerScoped = customerScoped;
        this.masterTemplateId = UUID.fromString(masterTemplateId);
    }

    String en() { return en; }
    String ar() { return ar; }
    boolean customerScoped() { return customerScoped; }
    UUID masterTemplateId() { return masterTemplateId; }
}
