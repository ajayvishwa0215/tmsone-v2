package com.tmsone.platform.commercial;

import com.tmsone.platform.iam.CurrentUser;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class IntakeCarrierInvoiceDraft {
    private final CommercialBillingStore store;
    private final CommercialSettlementService settlements;

    IntakeCarrierInvoiceDraft(CommercialBillingStore store,CommercialSettlementService settlements) {
        this.store = store;
        this.settlements = settlements;
    }

    public Map<String,Object> create(CurrentUser user,UUID tenant,UUID branch,UUID trip,UUID carrierId,String carrier,
            String currency,String reference,BigDecimal netAmount,String notes) {
        var scope = store.scope(user,tenant,branch,"create");
        if (!scope.currency().equalsIgnoreCase(currency)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "Review the invoice currency. It must match the branch currency.");
        return settlements.create(scope,new CommercialBillingInputs.Settlement(trip,"CARRIER",null,carrier,
            "FIXED",BigDecimal.ONE,netAmount,BigDecimal.ZERO,BigDecimal.ZERO,reference,notes,null,null,null,carrierId));
    }
}
