package com.tmsone.platform.agents;

import com.tmsone.platform.iam.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

public interface AgentAction {
    static String version(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException problem) {
            throw new IllegalStateException(problem);
        }
    }
    enum Kind {
        TRIP_DRAFT("transport"), DRIVER_MESSAGE("digital"), POD_FOLLOW_UP("digital"), INVOICE_DRAFT("finance");
        private final String module;
        Kind(String module) { this.module=module; }
        public String permission(String action) { return module+"."+action; }
    }

    record Context(UUID tenant,UUID branch,CurrentUser user) { }
    record Target(UUID id,String reference,String detail) { }
    record Snapshot(String version,String reference,String detail,String amount,String currency,String vehicle,String driver,
                    String departure,String arrival,String message) { }
    record Receipt(UUID id,String reference) { }

    boolean supports(Kind kind);
    List<Target> candidates(Context scope,Kind kind);
    Snapshot prepare(Context scope,Kind kind,UUID source,Integer duration,String message,boolean arabic);
    Receipt execute(Context scope,Kind kind,UUID source,Integer duration,Snapshot snapshot);
}
