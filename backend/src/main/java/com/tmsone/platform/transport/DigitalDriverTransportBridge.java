package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.TransportInputs.*;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** Reuses transport execution inside the transaction of its authorized driver workflow. */
@Component
public class DigitalDriverTransportBridge {
    private final TransportService transport;

    DigitalDriverTransportBridge(TransportService transport) {
        this.transport = transport;
    }

    public void act(UUID tenant, UUID branch, UUID actor, UUID trip, ActionInput input) {
        transport.actOnTrip(new TransportScope(tenant, branch, actor), trip, input);
    }

    public boolean recordPod(UUID tenant, UUID branch, UUID actor, UUID trip, UUID order, PodInput input, MultipartFile file) {
        return !Boolean.TRUE.equals(transport.savePod(new TransportScope(tenant, branch, actor), trip, order, input, file).get("replayed"));
    }

    public Attachment tripDocument(UUID tenant, UUID branch, UUID actor, UUID trip, UUID document) {
        return attachment(transport.downloadDocument(new TransportScope(tenant, branch, actor), trip, document));
    }

    public Attachment proof(UUID tenant, UUID branch, UUID actor, UUID trip, UUID order) {
        return attachment(transport.downloadPod(new TransportScope(tenant, branch, actor), trip, order));
    }

    private static Attachment attachment(TransportService.Attachment file) {
        return new Attachment(file.fileName(), file.contentType(), file.bytes());
    }

    public record Attachment(String fileName, String contentType, byte[] bytes) { }
}
