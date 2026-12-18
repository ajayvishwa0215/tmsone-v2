package com.tmsone.platform.transport;

import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** The operational booking entry point used by approved customer requests. */
@Service
public class TransportOrderBooking {
    private final TransportCatalog catalog;

    TransportOrderBooking(TransportCatalog catalog) {
        this.catalog = catalog;
    }

    public UUID book(UUID tenantId, UUID branchId, UUID actor, TransportInputs.OrderInput request) {
        return (UUID) catalog.saveOrder(new TransportScope(tenantId, branchId, actor), null, request).get("id");
    }

    public UUID book(UUID tenantId, UUID branchId, UUID actor, TransportInputs.OrderInput request, JsonNode acceptedSnapshot) {
        return (UUID) catalog.saveOrder(new TransportScope(tenantId,branchId,actor),null,request,acceptedSnapshot).get("id");
    }

    public MasterValues previewMasters(UUID tenantId,UUID branchId,UUID actor,TransportInputs.OrderInput request,JsonNode previous) {
        var result=catalog.previewOrderMasters(new TransportScope(tenantId,branchId,actor),request,previous);
        return new MasterValues(result.pickup(),result.delivery(),result.cargo(),result.unit(),result.pickupContact(),
            result.deliveryContact(),result.links(),result.snapshot());
    }

    public record MasterValues(String pickup,String delivery,String cargo,String unit,String pickupContact,String deliveryContact,
                               String links,String snapshot) { }
}
