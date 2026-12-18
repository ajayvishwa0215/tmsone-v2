package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportCatalog.clean;
import static com.tmsone.platform.transport.TransportCatalog.invalid;

import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.master.MasterCatalog.Entry;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

final class TransportMasterDefaults {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final MasterCatalog catalog;

    TransportMasterDefaults(MasterCatalog catalog) { this.catalog=catalog; }

    record Defaults(String pickup,String delivery,String cargo,String unit,String pickupContact,String deliveryContact,
                    String links,String snapshot) { }

    Defaults resolve(TransportScope scope,TransportInputs.OrderInput order,Map<String,Object> previous) {
        var link=order.masterData();
        if (link==null) {
            if (previous!=null && previous.get("masterData") instanceof JsonNode master && !master.isEmpty()
                    && (!order.customerId().equals(previous.get("customerId"))
                    || !Objects.equals(clean(order.pickupLocation()),previous.get("pickupLocation"))
                    || !Objects.equals(clean(order.deliveryLocation()),previous.get("deliveryLocation"))
                    || !order.serviceType().equals(previous.get("serviceType"))))
                throw invalid("Review the master selections before changing the customer, location or service");
            return new Defaults(clean(order.pickupLocation()),clean(order.deliveryLocation()),clean(order.cargoDescription()),
                clean(order.unit()),clean(order.pickupContact()),clean(order.deliveryContact()),null,null);
        }
        ObjectNode ids=JSON.createObjectNode();
        ObjectNode snapshots=JSON.createObjectNode();
        JsonNode prior=previous!=null&&previous.get("masterSnapshot") instanceof JsonNode node?node:JSON.createObjectNode();
        var pickup=selection(scope,link.pickupLocationId(),"LOCATION","pickupLocation",prior,ids,snapshots);
        var delivery=selection(scope,link.deliveryLocationId(),"LOCATION","deliveryLocation",prior,ids,snapshots);
        var lane=selection(scope,link.laneId(),"LANE","lane",prior,ids,snapshots);
        var consignee=selection(scope,link.consigneeId(),"CONSIGNEE","consignee",prior,ids,snapshots);
        var commodity=selection(scope,link.commodityId(),"COMMODITY","commodity",prior,ids,snapshots);
        selection(scope,link.packageId(),"HANDLING_UNIT","package",prior,ids,snapshots);
        var milestones=selection(scope,link.milestoneTemplateId(),"MILESTONE_TEMPLATE","milestoneTemplate",prior,ids,snapshots);
        if (!lane.isMissingNode()
                && (!matching(lane,"originId",link.pickupLocationId()) || !matching(lane,"destinationId",link.deliveryLocationId())))
            throw invalid("Select the pickup and delivery locations defined on this lane");
        if (!consignee.isMissingNode()
                && (!matching(consignee,"customerId",order.customerId()) || !matching(consignee,"locationId",link.deliveryLocationId())))
            throw invalid("Select a consignee for this customer and delivery location");
        String service=field(milestones,"serviceType");
        if (service!=null && !service.equals(order.serviceType())) throw invalid("Select a milestone template for this service type");
        return new Defaults(use(pickup,"name",order.pickupLocation()),use(delivery,"name",order.deliveryLocation()),
            use(commodity,"name",order.cargoDescription()),first(clean(order.unit()),field(commodity,"unit")),
            first(clean(order.pickupContact()),field(pickup,"contactName")),
            first(clean(order.deliveryContact()),first(field(consignee,"contactName"),field(delivery,"contactName"))),
            ids.toString(),snapshots.toString());
    }

    private JsonNode selection(TransportScope scope,UUID id,String kind,String key,JsonNode previous,ObjectNode links,ObjectNode snapshots) {
        if (id==null) return snapshots.path(key);
        links.put(key+"Id",id.toString());
        JsonNode prior=previous.path(key);
        JsonNode item=id.toString().equals(prior.path("id").asText())?prior:JSON.valueToTree(active(scope,id,kind));
        snapshots.set(key,item);
        return item;
    }

    Entry active(TransportScope scope, UUID id, String kind) {
        return catalog.requireActive(scope.tenantId(),scope.branchId(),id,kind);
    }

    Entry reason(TransportScope scope,UUID id,String note,Set<String> contexts) {
        return catalog.validateReason(scope.tenantId(),scope.branchId(),id,note,contexts);
    }

    static JsonNode json(String text) { return text==null?null:JSON.readTree(text); }
    static String snapshot(Entry entry) { return entry==null?null:JSON.writeValueAsString(entry); }
    static String field(JsonNode entry,String key) { return clean(entry.path("details").path(key).asText(null)); }
    private static boolean matching(JsonNode entry,String key,UUID id) { return id!=null&&id.toString().equals(field(entry,key)); }
    private static String first(String a,String b) { return a==null?b:a; }
    private static String use(JsonNode item,String key,String fallback) { return first(clean(item.path(key).asText(null)),clean(fallback)); }
}
