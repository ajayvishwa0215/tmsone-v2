package com.tmsone.platform.commercial;

import com.tmsone.platform.agents.AgentAction;
import com.tmsone.platform.settings.OperatingSettings;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class AgentInvoiceDraft implements AgentAction {
    private final CommercialBillingService billing;
    private final CommercialBillingStore store;
    private final OperatingSettings settings;

    AgentInvoiceDraft(CommercialBillingService billing,CommercialBillingStore store,OperatingSettings settings) {
        this.billing=billing;
        this.store=store;
        this.settings=settings;
    }
    public boolean supports(Kind kind) { return kind==Kind.INVOICE_DRAFT; }

    public List<Target> candidates(Context c,Kind kind) {
        var scope=store.scope(c.user(),c.tenant(),c.branch(),"view");
        return ((List<?>)billing.workspace(scope).get("delivered")).stream().map(record->(Map<?,?>)record)
            .filter(row->Boolean.TRUE.equals(row.get("proofReady"))).limit(100)
            .map(row->new Target((UUID)row.get("orderId"),(String)row.get("orderReference"),(String)row.get("customerName"))).toList();
    }

    public Snapshot prepare(Context c,Kind kind,UUID source,Integer duration,String message,boolean arabic) {
        var scope=store.scope(c.user(),c.tenant(),c.branch(),"view");
        var info=billing.preview(scope,source);
        var order=(Map<?,?>)info.get("order");
        int terms=settings.defaults(c.tenant(),c.branch()).paymentTermsDays();
        return new Snapshot(version(scope,order,info.get("lines"),terms),(String)order.get("orderReference"),(String)order.get("customerName"),
            ((BigDecimal)info.get("expectedNetAmount")).toPlainString(),scope.currency(),null,null,null,null,null);
    }

    public Receipt execute(Context c,Kind kind,UUID source,Integer duration,Snapshot snapshot) {
        var scope=store.scope(c.user(),c.tenant(),c.branch(),"create");
        int terms=settings.defaults(c.tenant(),c.branch()).paymentTermsDays();
        var request=new CommercialBillingInputs.Invoice(List.of(source),scope.today(),terms,scope.taxRate(),
            null,null,null,null,null,null);
        var prepared=billing.prepare(scope,request);
        var order=prepared.orders().getFirst();
        if (!version(scope,order,prepared.lines().stream().map(CommercialBillingService.TaxedLine::preview).toList(),terms)
                .equals(snapshot.version())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Pricing or tax setup changed. Review a new invoice proposal");
        }
        var result=billing.createPrepared(scope,request,prepared);
        var invoice=(Map<?,?>)result.get("invoice");
        if (!"DRAFT".equals(invoice.get("status")) || ((BigDecimal)invoice.get("netAmount")).compareTo(new BigDecimal(snapshot.amount()))!=0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Pricing changed. Review a new invoice proposal");
        return new Receipt((UUID)invoice.get("id"),(String)invoice.get("reference"));
    }

    private static String version(CommercialBillingStore.Scope scope,Map<?,?> order,Object lines,int terms) {
        return AgentAction.version(order.toString()+"|"+lines+"|"+scope.taxRate()+"|"+scope.today()+"|"+terms);
    }
}
