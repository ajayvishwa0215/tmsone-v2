package com.tmsone.platform.commercial;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

record CommercialRateQuote(UUID contractId, UUID rateVersionId, String currency, String basis,
                           BigDecimal quantity, BigDecimal unitRate, BigDecimal baseAmount,
                           BigDecimal fuelSurcharge, BigDecimal accessorialAmount, BigDecimal total,
                           String source, List<CommercialRateCharge> accessorials, String warning) { }

record CommercialRateCharge(String code, BigDecimal amount) { }
