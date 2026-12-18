package com.tmsone.platform.digital;

import com.tmsone.platform.iam.CurrentUser;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class ScheduledCarrierTender {
    private final DigitalAccess access;
    private final DigitalCarrierTenders tenders;

    ScheduledCarrierTender(DigitalAccess access,DigitalCarrierTenders tenders) {
        this.access=access;
        this.tenders=tenders;
    }

    public void require(CurrentUser user, UUID tenant, UUID branch) {
        access.require(user,tenant,branch,"create",null);
    }

    public Map<String,Object> makeDraft(CurrentUser user, UUID tenant, UUID branch, UUID trip, UUID carrier,
            LocalDateTime pickup, LocalDateTime responseDue, BigDecimal budget) {
        var scope=access.require(user,tenant,branch,"create",null);
        return tenders.save(scope,null,new DigitalCarrierInputs.Tender(trip,pickup,responseDue,budget,null,List.of(carrier)));
    }
}
