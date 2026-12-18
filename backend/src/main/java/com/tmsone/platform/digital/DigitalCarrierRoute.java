package com.tmsone.platform.digital;

import java.util.UUID;

public final class DigitalCarrierRoute {
    private DigitalCarrierRoute() { }

    public static boolean matches(UUID firstId,String firstName,UUID secondId,String secondName) {
        if (firstId!=null && secondId!=null) return firstId.equals(secondId);
        return firstName!=null && secondName!=null && firstName.strip().equalsIgnoreCase(secondName.strip());
    }
}
