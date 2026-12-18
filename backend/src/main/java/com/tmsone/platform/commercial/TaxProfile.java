package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.clean;
import static com.tmsone.platform.commercial.CommercialBillingStore.decimal;
import static com.tmsone.platform.commercial.CommercialBillingStore.invalid;

import java.math.BigDecimal;
import java.util.Map;

record TaxProfile(String regime, String sellerAddress, String customerAddress, boolean customerRegistered,
                  String sellerTaxId, String customerTaxId) {
    static TaxProfile fromInvoice(Map<String,Object> invoice) {
        String regime = (String) invoice.get("documentRegime");
        String seller = (String) invoice.get("sellerTaxId");
        String customer = (String) invoice.get("customerTaxId");
        return new TaxProfile("LEGACY".equals(regime) ? defaultRegime(decimal(invoice,"taxRate"),seller) : regime,
            (String) invoice.get("sellerAddress"), (String) invoice.get("customerAddress"),
            invoice.get("customerRegistered") instanceof Boolean registered ? registered : clean(customer) != null, seller, customer);
    }

    static TaxProfile convert(CommercialBillingInputs.TaxIdentity input, String oldSeller, String oldCustomer, BigDecimal rate) {
        return convert(input,oldSeller,oldCustomer,defaultRegime(rate,oldSeller));
    }

    static TaxProfile convert(CommercialBillingInputs.TaxIdentity input, String oldSeller, String oldCustomer, String defaultRegime) {
        if (input == null) {
            return new TaxProfile(defaultRegime,null,null,clean(oldCustomer) != null,clean(oldSeller),clean(oldCustomer));
        }
        String seller = clean(input.sellerTaxId());
        String customer = clean(input.customerTaxId());
        boolean registered = Boolean.TRUE.equals(input.customerRegistered());
        if (!registered && customer != null) {
            throw invalid("Select a tax-registered customer to record a customer tax ID");
        }
        return new TaxProfile(input.regime(),clean(input.sellerAddress()),clean(input.customerAddress()),registered,seller,customer);
    }

    void validate(String currency, BigDecimal rate) {
        if ("CONFIGURED_TAX".equals(regime)) {
            if (customerRegistered && clean(customerTaxId) == null) {
                throw invalid("A tax ID is required for a registered customer");
            }
            return;
        }
        if (!"UAE_VAT".equals(regime)) {
            validateRate(rate);
            return;
        }
        if (!"AED".equals(currency.strip())) throw invalid("This local UAE VAT document workflow requires AED");
        validateRate(rate);
        if (clean(sellerAddress) == null || !validTrn(sellerTaxId)) {
            throw invalid("A seller address and 15-digit UAE Tax Registration Number are required");
        }
        if (customerRegistered && (clean(customerAddress) == null || !validTrn(customerTaxId))) {
            throw invalid("The registered customer's address and 15-digit UAE Tax Registration Number are required");
        }
    }

    void validateRate(BigDecimal rate) {
        if ("COMMERCIAL".equals(regime) && rate.signum() != 0) {
            throw invalid("Choose tax document details for an invoice containing taxable charges");
        }
        if ("UAE_VAT".equals(regime) && rate.signum() != 0 && rate.compareTo(BigDecimal.valueOf(5)) != 0) {
            throw invalid("Use 5% standard-rated or 0% zero-rated UAE VAT");
        }
    }

    static String defaultRegime(BigDecimal rate, String seller) {
        return rate.signum() > 0 || clean(seller) != null ? "UAE_VAT" : "COMMERCIAL";
    }

    private static boolean validTrn(String value) {
        return value != null && value.matches("[0-9]{15}");
    }
}
