package com.tmsone.platform.integrations;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

final class IntegrationInputs {
    private IntegrationInputs() { }

    record Connector(
        @NotBlank @Size(max=80) @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9_-]*") String key,
        @NotBlank @Size(max=160) String name,
        @NotNull Provider provider,
        @NotNull Direction direction,
        @NotNull @Size(min=1,max=12) List<@NotNull Domain> domains,
        @Size(max=500) String endpoint,
        @NotBlank @Size(max=30) @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9._-]*") String adapterVersion,
        @Size(max=180) @Pattern(regexp="(?:vault|env|secret):[A-Za-z0-9][A-Za-z0-9._/-]*") String secretReference,
        Boolean clearSecretReference,
        @Size(max=30) List<@NotNull @Valid Mapping> mappings
    ) { }

    record Mapping(@NotBlank @Size(max=100) @Pattern(regexp="[A-Za-z][A-Za-z0-9._-]*") String source,
                   @NotBlank @Size(max=100) @Pattern(regexp="[A-Za-z][A-Za-z0-9._-]*") String target) { }

    record Action(@NotNull Transition action, @Size(max=500) String reason) { }
    record Preview(@NotNull UUID connectorId) { }

    enum Transition { ACTIVATE, PAUSE }
    enum Direction { INBOUND, OUTBOUND, BIDIRECTIONAL }
    enum Provider { ERP, GPS_TELEMATICS, FUEL_CARD, EDI, CUSTOMER_API, IOT, MOBILE, MAIL, MAPS, GENERIC_API }
    enum Domain {
        MASTER_DATA, ORDERS, TRIP_STATUS, PROOF_OF_DELIVERY, INVOICES, SETTLEMENTS, PAYMENTS, POSITION,
        ODOMETER, SENSOR_DATA, FUEL_TRANSACTIONS, DRIVER_EXPENSES, NOTIFICATIONS, DISTANCE_AND_TRAFFIC
    }
}
