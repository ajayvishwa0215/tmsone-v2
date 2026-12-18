package com.tmsone.platform.commercial;

import com.tmsone.platform.digital.DigitalAccess;
import com.tmsone.platform.documents.DocumentDesignerService;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DigitalInvoicePrint {
    private final CommercialBillingStore store;
    private final CommercialBillingService billing;
    private final DocumentDesignerService documentDesigner;

    DigitalInvoicePrint(CommercialBillingStore store, CommercialBillingService billing, DocumentDesignerService documentDesigner) {
        this.store = store;
        this.billing = billing;
        this.documentDesigner = documentDesigner;
    }

    @Transactional(readOnly=true)
    public String renderIssued(DigitalAccess.Scope caller, UUID invoice, boolean arabic) {
        if (!caller.internal() && !"CUSTOMER".equals(caller.kind())) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Issued document access is scoped to the customer");
        }
        var scope = new CommercialBillingStore.Scope(caller.tenant(),caller.branch(),caller.actor(),caller.currency(),
            BigDecimal.ZERO,"",caller.timezone(),null);
        String customerFilter = caller.internal() ? "" : " AND customer_id=:customer";
        store.one(scope,"Issued invoice", """
            SELECT id FROM commercial_invoices WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND status='ISSUED'
            """ + customerFilter,"id",invoice,"customer",caller.subjectId());
        var record = CommercialBillingPdf.invoiceRecord(billing.details(scope,invoice),arabic);
        return documentDesigner.format(caller.tenant(), caller.branch(), CommercialBillingPdf.invoiceType(record),
            record.customerId(), record.document(), record.values()).html();
    }
}
