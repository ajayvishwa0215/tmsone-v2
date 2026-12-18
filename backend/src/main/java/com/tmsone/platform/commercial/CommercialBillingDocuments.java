package com.tmsone.platform.commercial;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

final class CommercialBillingDocuments {
    private CommercialBillingDocuments() { }

    @SuppressWarnings("unchecked")
    static Export settlement(Map<String, Object> details) {
        var row = (Map<String, Object>) details.get("settlement");
        var keys = new java.util.ArrayList<>(List.of("reference","tripReference","vehicleCode","payeeType","payeeName","status","currency","serviceOn","settlementCycle","paymentDueOn","payBasis",
            "units","unitRate","baseAmount","allowances","deductions","netAmount","sourceReference","paymentReference","exportReference",
            "driverSplitBasis","carrierRecoveryId"));
        if (row.get("mainLegMode") != null) keys.addAll(List.of("shipmentReference","mainLegMode","bookingReference"));
        String data = keys.stream().map(row::get).map(CommercialBillingDocuments::csv).collect(Collectors.joining(","));
        return new Export(row.get("reference") + ".csv", "\ufeff" + String.join(",", keys) + "\r\n" + data + "\r\n");
    }

    private static String csv(Object value) {
        String text = value == null ? "" : value.toString();
        String leading = text.stripLeading();
        if (value instanceof String && (!leading.isEmpty() && "=+-@".indexOf(leading.charAt(0)) >= 0
                || !text.isEmpty() && "\t\r\n".indexOf(text.charAt(0)) >= 0)) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"","\"\"") + "\"";
    }

    record Export(String filename, String content) { }
}
