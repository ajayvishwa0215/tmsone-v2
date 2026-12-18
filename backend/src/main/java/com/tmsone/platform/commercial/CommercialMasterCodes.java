package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialRateStore.invalid;

import com.tmsone.platform.master.MasterCatalog;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class CommercialMasterCodes {
    static final String CODE = "[A-Z0-9][A-Z0-9_.-]{0,39}";
    static final Set<String> SYSTEM_CHARGES = Set.of("BASE", "FUEL_SURCHARGE");
    private static final Set<String> COST_CATEGORIES = Set.of("FUEL","DRIVER","MAINTENANCE","PARTS","LABOUR",
        "TYRES","TOLLS","SUBCONTRACTOR","LOADING","UNLOADING","INSURANCE","LEASE_DEPRECIATION","OWNERSHIP","OTHER");

    private final MasterCatalog catalog;

    CommercialMasterCodes(MasterCatalog catalog) {
        this.catalog = catalog;
    }

    List<Choice> accessorials(UUID tenant, UUID branch) {
        return catalog.list(tenant,branch,"CHARGE_CODE").stream()
            .filter(entry -> entry.active() && canSell(entry) && !SYSTEM_CHARGES.contains(entry.code()))
            .map(CommercialMasterCodes::choice).toList();
    }

    List<Choice> expenses(UUID tenant, UUID branch) {
        return catalog.list(tenant,branch,"EXPENSE_CODE").stream()
            .filter(entry -> entry.active() && COST_CATEGORIES.contains(category(entry)))
            .map(CommercialMasterCodes::choice).toList();
    }

    void requireAccessorial(UUID tenant, UUID branch, String code) {
        catalog.findCode(tenant,branch,"CHARGE_CODE",code)
            .filter(entry -> entry.active() && canSell(entry) && !SYSTEM_CHARGES.contains(entry.code()))
            .orElseThrow(() -> invalid("Select an active sales accessorial in this branch"));
    }

    java.util.Optional<MasterCatalog.Entry> charge(UUID tenant, UUID branch, String code) {
        return catalog.findCode(tenant,branch,"CHARGE_CODE",code);
    }

    String expenseCategory(UUID tenant, UUID branch, String code) {
        return catalog.findCode(tenant,branch,"EXPENSE_CODE",code)
            .filter(entry -> entry.active() && COST_CATEGORIES.contains(category(entry)))
            .map(CommercialMasterCodes::category)
            .orElseThrow(() -> invalid("Select an active expense code in this branch"));
    }

    boolean exists(UUID tenant, UUID branch, String kind, String code) {
        return catalog.findCode(tenant,branch,kind,code).isPresent();
    }

    boolean mappedCharge(UUID tenant, UUID branch, String code, boolean sales) {
        return catalog.findCode(tenant,branch,"CHARGE_CODE",code)
            .filter(entry -> canMapCharge(entry,sales)).isPresent();
    }

    List<MasterCatalog.Entry> mappingCharges(UUID tenant, UUID branch, boolean sales) {
        return catalog.list(tenant,branch,"CHARGE_CODE").stream().filter(entry -> canMapCharge(entry,sales)).toList();
    }

    List<MasterCatalog.Entry> mappingExpenses(UUID tenant, UUID branch) {
        return catalog.list(tenant,branch,"EXPENSE_CODE");
    }

    private static boolean canMapCharge(MasterCatalog.Entry entry, boolean sales) {
        return sales ? canSell(entry) : Set.of("BUY","BOTH").contains(usage(entry));
    }

    private static String usage(MasterCatalog.Entry entry) {
        return entry.details().path("usage").asText();
    }

    private static boolean canSell(MasterCatalog.Entry entry) {
        return Set.of("SELL","BOTH").contains(usage(entry));
    }

    private static String category(MasterCatalog.Entry entry) {
        return entry.details().path("costCategory").asText();
    }

    private static Choice choice(MasterCatalog.Entry entry) {
        String category = category(entry);
        String tax = entry.details().hasNonNull("taxCategoryId") ? entry.details().path("taxCategory").asText(null) : null;
        return new Choice(entry.code(),entry.name(),entry.nameAr(),category.isBlank() ? null : category,tax);
    }

    record Choice(String code, String name, String nameAr, String costCategory, String taxCategoryCode) { }
}
