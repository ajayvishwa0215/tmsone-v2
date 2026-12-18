package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.master.MasterCatalog;
import com.tmsone.platform.master.MasterCatalog.Entry;
import com.tmsone.platform.transport.TransportInputs.MasterLinks;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class DigitalCustomerMasterChoices {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final MasterLinks NO_LINKS=new MasterLinks(null,null,null,null,null,null,null);
    private static final Map<String,List<String>> FIELDS=Map.of(
        "LOCATION", List.of("contactName"),
        "LANE", List.of("originId","destinationId"),
        "CONSIGNEE", List.of("customerId","locationId","contactName"),
        "COMMODITY", List.of("unit","unitWeightKg"),
        "HANDLING_UNIT", List.of(),
        "MILESTONE_TEMPLATE", List.of("serviceType")
    );

    private final MasterCatalog catalog;
    private final DigitalCustomerStore db;

    DigitalCustomerMasterChoices(MasterCatalog catalog,DigitalCustomerStore db) {
        this.catalog=catalog;
        this.db=db;
    }

    List<Choice> list(Scope scope,UUID customer) {
        db.requireCustomer(scope,customer);
        Map<String,List<Entry>> records=catalog.list(scope.tenant(),scope.branch(),null).stream()
            .filter(row -> row.active() && FIELDS.containsKey(row.kind()))
            .filter(row -> !"CONSIGNEE".equals(row.kind()) || customer.toString().equals(field(row,"customerId")))
            .collect(Collectors.groupingBy(Entry::kind));
        Set<String> customerSites=records.getOrDefault("CONSIGNEE",List.of()).stream()
            .map(row -> field(row,"locationId")).collect(Collectors.toSet());
        Set<String> sites=records.getOrDefault("LOCATION",List.of()).stream()
            .map(row -> row.id().toString())
            .filter(id -> scope.internal() || customerSites.contains(id))
            .collect(Collectors.toSet());
        return records.values().stream().flatMap(List::stream)
            .filter(row -> switch (row.kind()) {
                case "LOCATION" -> sites.contains(row.id().toString());
                case "CONSIGNEE" -> sites.contains(field(row,"locationId"));
                case "LANE" -> sites.contains(field(row,"originId")) && sites.contains(field(row,"destinationId"));
                default -> true;
            }).map(DigitalCustomerMasterChoices::choice).toList();
    }

    List<Reason> withdrawalReasons(Scope scope) {
        return catalog.list(scope.tenant(),scope.branch(),"REASON_CODE").stream().filter(Entry::active)
            .filter(row -> "CANCELLATION".equals(field(row,"context"))).map(Reason::fromMaster).toList();
    }

    String withdrawalSnapshot(Scope scope,UUID reasonId,String note) {
        var selected = catalog.validateReason(scope.tenant(),scope.branch(),reasonId,note,Set.of("CANCELLATION"));
        return selected == null ? null : JSON.writeValueAsString(Reason.fromMaster(selected));
    }

    void requireSelections(Scope scope,UUID customer,MasterLinks links,MasterLinks previous) {
        if (links == null || links.equals(NO_LINKS) || links.equals(previous)) return;
        Map<UUID,String> visible=new HashMap<>();
        list(scope,customer).forEach(row -> visible.put(row.id(),row.kind()));
        var prior = previous == null ? NO_LINKS : previous;
        require(visible,links.pickupLocationId(),prior.pickupLocationId(),"LOCATION");
        require(visible,links.deliveryLocationId(),prior.deliveryLocationId(),"LOCATION");
        require(visible,links.laneId(),prior.laneId(),"LANE");
        require(visible,links.consigneeId(),prior.consigneeId(),"CONSIGNEE");
        require(visible,links.commodityId(),prior.commodityId(),"COMMODITY");
        require(visible,links.packageId(),prior.packageId(),"HANDLING_UNIT");
        require(visible,links.milestoneTemplateId(),prior.milestoneTemplateId(),"MILESTONE_TEMPLATE");
    }

    private static void require(Map<UUID,String> visible,UUID id,UUID previous,String kind) {
        if (id != null && !id.equals(previous) && !kind.equals(visible.get(id)))
            throw DigitalCustomerStore.invalid("Choose active master records available to this customer");
    }

    private static String field(Entry row,String key) {
        return row.details().path(key).asText("");
    }

    private static Choice choice(Entry row) {
        var details=JSON.createObjectNode();
        for (String key:FIELDS.get(row.kind())) {
            if (row.details().hasNonNull(key)) details.set(key,row.details().get(key));
        }
        return new Choice(row.id(),row.kind(),row.code(),row.name(),row.nameAr(),row.active(),row.version(),details);
    }

    record Choice(UUID id,String kind,String code,String name,String nameAr,boolean active,int version,JsonNode details) { }
    record Reason(UUID id,String code,String name,String nameAr,boolean requiresNotes) {
        static Reason fromMaster(Entry entry) {
            return new Reason(entry.id(),entry.code(),entry.name(),entry.nameAr(),entry.details().path("requiresNotes").asBoolean());
        }
    }
}
