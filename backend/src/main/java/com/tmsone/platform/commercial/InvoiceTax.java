package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.money;

import com.tmsone.platform.master.MasterCatalog;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Amounts are rounded per tax component and invoice line in the invoice's stored two-decimal money scale. */
record InvoiceTax(UUID categoryId, String categoryCode, String categoryName, String categoryNameAr,
                  List<Component> components) {
    record Component(String code, String name, String nameAr, BigDecimal rate, BigDecimal amount) {
        Component {
            rate = rate.stripTrailingZeros();
        }

        Component on(BigDecimal net) {
            return withAmount(money(net.multiply(rate).movePointLeft(2)));
        }

        Component withAmount(BigDecimal value) {
            return new Component(code,name,nameAr,rate,value);
        }
    }

    static InvoiceTax fromCategory(MasterCatalog.TaxCategory category, BigDecimal net) {
        return new InvoiceTax(category.id(),category.code(),category.name(),category.nameAr(),
            category.components().stream().map(item ->
                new Component(item.code(),item.name(),item.nameAr(),item.rate(),BigDecimal.ZERO).on(net)).toList());
    }

    static InvoiceTax fallback(BigDecimal rate, BigDecimal amount) {
        return new InvoiceTax(null,null,null,null,List.of(new Component("DEFAULT_TAX","Default tax","الضريبة الافتراضية",rate,amount)));
    }

    InvoiceTax on(BigDecimal net) {
        return new InvoiceTax(categoryId,categoryCode,categoryName,categoryNameAr,components.stream().map(item -> item.on(net)).toList());
    }

    BigDecimal rate() {
        return components.stream().map(Component::rate).reduce(BigDecimal.ZERO,BigDecimal::add);
    }

    BigDecimal amount() {
        return components.stream().map(Component::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
    }

    void putOn(Map<String,Object> line) {
        line.put("taxCategoryCode",categoryCode);
        line.put("taxCategoryName",categoryName);
        line.put("taxCategoryNameAr",categoryNameAr);
        line.put("taxComponents",components);
        line.put("taxRate",rate());
        line.put("taxAmount",amount());
    }

    static List<Component> totals(List<InvoiceTax> lines) {
        record Key(String code,String name,String nameAr,BigDecimal rate,boolean fallback) { }
        var totals = new LinkedHashMap<Key,Component>();
        for (var line : lines) {
            for (var item : line.components()) {
                var key = new Key(item.code(),item.name(),item.nameAr(),item.rate(),line.categoryId()==null);
                totals.merge(key,item,(previous,current) -> previous.withAmount(previous.amount().add(current.amount())));
            }
        }
        return List.copyOf(totals.values());
    }
}
