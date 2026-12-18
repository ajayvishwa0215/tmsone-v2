package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.digital.DigitalFiles.FileData;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class IntakeDeliveryEvidence {
    private final DigitalDocuments documents;

    IntakeDeliveryEvidence(DigitalDocuments documents) {
        this.documents = documents;
    }

    public UUID attach(Scope scope,UUID orderId,String title,String notes,FileData file) {
        return documents.create(scope,new DigitalDocuments.Upload(title,"DELIVERY_PROOF",
            DigitalDocuments.LinkType.ORDER,orderId,"INTERNAL",null,notes),file);
    }
}
