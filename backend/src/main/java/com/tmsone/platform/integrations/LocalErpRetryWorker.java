package com.tmsone.platform.integrations;

import com.tmsone.platform.database.DatabaseScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class LocalErpRetryWorker {
    private static final Logger LOG = LoggerFactory.getLogger(LocalErpRetryWorker.class);
    private final LocalErpSimulator simulator;

    LocalErpRetryWorker(LocalErpSimulator simulator) {
        this.simulator = simulator;
    }

    @Scheduled(fixedDelay=2_000, initialDelay=2_000)
    public void retryDueDeliveries() {
        var branch = simulator.retryBranch();
        if (branch==null) return;
        try (var binding = DatabaseScope.bind(branch)) {
            for (int processed=0; processed<20 && simulator.retryNextDue(branch); processed++) {
                // Each attempt commits separately before the next delivery is claimed.
            }
        } catch (RuntimeException failure) {
            LOG.warn("Could not process local ERP retries for branch {}",branch.branch(),failure);
        }
    }
}
