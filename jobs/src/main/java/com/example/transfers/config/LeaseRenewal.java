package com.example.transfers.config;

import io.micrometer.core.instrument.Counter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

/** Keeps the lease of a running job. It never throws: that would end the renewals, and a short outage would lose the lease. */
@Slf4j
@RequiredArgsConstructor
class LeaseRenewal implements Runnable {

    private final JobLease lease;
    private final String jobName;
    private final Counter failures;

    @Override
    public void run() {
        try {
            if (!lease.renew()) {
                failures.increment();
                log.warn("Job {} still runs, but its lease ended, so another copy can run it too", jobName);
            }
        } catch (DataAccessException exception) {
            failures.increment();
            log.warn("Job {} still runs, but its lease could not be renewed", jobName, exception);
        }
    }
}
