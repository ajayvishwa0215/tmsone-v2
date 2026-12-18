package com.tmsone.platform.transport;

import java.util.UUID;

record TransportScope(UUID tenantId, UUID branchId, UUID userId) { }
