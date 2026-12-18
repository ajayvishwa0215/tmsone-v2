package com.tmsone.platform.fleet;

import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class TyreLayout {
    static final List<String> LEGACY_POSITIONS = List.of(
        "FRONT_LH", "FRONT_RH", "REAR_LH_OUTER", "REAR_LH_INNER", "REAR_RH_OUTER", "REAR_RH_INNER",
        "AXLE_2_LH", "AXLE_2_RH", "AXLE_3_LH", "AXLE_3_RH", "SPARE"
    );

    private TyreLayout() { }

    static List<String> positions(String kind, Integer tyres, Integer declaredAxles) {
        if (tyres == null) return LEGACY_POSITIONS;

        boolean trailer = "TRAILER".equals(kind);
        int maximum = trailer ? 80 : 78;
        if (tyres < 2 || tyres > maximum || tyres % 2 != 0) {
            throw invalid("Enter an even number of road tyres between 2 and " + maximum);
        }
        int inferredAxles = Math.max(tyres == 2 ? 1 : 2, Math.ceilDiv(tyres + (trailer ? 0 : 2), 4));
        int axles = declaredAxles == null ? inferredAxles : declaredAxles;
        if (tyres < 2 * axles || tyres > 4 * axles - (trailer ? 0 : 2)) {
            throw invalid("The number of tyres does not fit the recorded axle count");
        }

        // Each axle starts with a left and right tyre. Add the remaining pairs from the rear.
        int firstDualAxle = axles - (tyres - 2 * axles) / 2 + 1;
        List<String> positions = new ArrayList<>(tyres + 1);
        for (int axle = 1; axle <= axles; axle++) {
            boolean rear = axle > 1 && axle == axles;
            String prefix = axle == 1 ? "FRONT" : rear ? "REAR" : "AXLE_" + axle;
            String outer = rear ? "_OUTER" : "";
            positions.add(prefix + "_LH" + outer);
            if (axle >= firstDualAxle) {
                positions.add(prefix + "_LH_INNER");
                positions.add(prefix + "_RH_INNER");
            }
            positions.add(prefix + "_RH" + outer);
        }
        positions.add("SPARE");
        return List.copyOf(positions);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
