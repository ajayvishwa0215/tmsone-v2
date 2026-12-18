package com.tmsone.platform.analytics;

import com.tmsone.platform.database.DatabaseScope;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@EnableScheduling
class AnalyticsReportWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AnalyticsReportWorker.class);
    private final AnalyticsReportJobs jobs;

    AnalyticsReportWorker(AnalyticsReportJobs jobs) {
        this.jobs = jobs;
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 15_000)
    public void processQueue() {
        for (DatabaseScope.Branch branch : jobs.activeQueueBranches()) {
            try {
                DatabaseScope.withBranch(branch, () -> {
                    processBranch(branch);
                    return null;
                });
            } catch (RuntimeException error) {
                LOG.warn("Could not process scheduled report queue for branch {}", branch.branch(), error);
            }
        }
    }

    private void processBranch(DatabaseScope.Branch branch) {
        for (UUID id : jobs.dueSchedules(branch)) {
            try {
                jobs.enqueueDue(id);
            } catch (RuntimeException error) {
                LOG.warn("Could not queue scheduled report {}", id, error);
            }
        }
        for (UUID id : jobs.queuedRuns(branch)) execute(id, true);
    }

    void execute(UUID id, boolean skipLocked) {
        try {
            jobs.execute(id,skipLocked);
        } catch (ResponseStatusException error) {
            jobs.failed(id,error.getReason()==null?"Report access is unavailable":error.getReason());
        } catch (RuntimeException error) {
            LOG.warn("Report run {} did not complete",id,error);
            jobs.failed(id,"The report could not be generated. Try running it again.");
        }
    }
}
