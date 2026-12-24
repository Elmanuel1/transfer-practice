package com.example.transfers.config;

import com.example.transfers.config.Job.WithoutRedis;
import io.micrometer.core.instrument.Counter;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Runs one job when this copy of the app gets the lease for it, and keeps the lease until the job ends. */
@Slf4j
class JobRunner implements Runnable {

    private final JobLease lease;
    private final Job job;
    private final Counter taken;
    private final Counter held;
    private final Counter redisDown;
    private final Counter failedRenewals;
    private final Counter failures;

    JobRunner(StringRedisTemplate redis, Metrics metrics, Job job) {
        this.lease = new JobLease(redis, job);
        this.job = job;
        String name = "job.turns";
        String description = "Times a copy of an app wanted to run a job, by what came of it";
        taken = metrics.counter(name, description, "job", job.name(), "result", "taken");
        held = metrics.counter(name, description, "job", job.name(), "result", "held-by-another-copy");
        redisDown = metrics.counter(name, description, "job", job.name(), "result", "redis-down");
        failedRenewals = metrics.counter(
                "job.lease.renewal.failures",
                "Times a running job could not keep its lease, so another copy could run it too",
                "job",
                job.name());
        failures = metrics.counter("job.failures", "Runs of a job that failed", "job", job.name());
    }

    @Override
    public void run() {
        try {
            if (!lease.take()) {
                held.increment();
                return;
            }
        } catch (DataAccessException exception) {
            redisDown.increment();
            log.warn("Job {}: Redis is down, so every copy does this: {}", job.name(), job.withoutRedis(), exception);
            if (job.withoutRedis() == WithoutRedis.RUN) {
                runJob();
            }
            return;
        }
        taken.increment();
        long third = lease.length().dividedBy(3).toNanos();
        // Its own thread, because the job keeps this one busy. Closing it stops the renewals.
        try (ScheduledExecutorService renewals =
                Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory())) {
            renewals.scheduleAtFixedRate(new LeaseRenewal(lease, job.name(), failedRenewals), third, third, TimeUnit.NANOSECONDS);
            runJob();
        }
    }

    private void runJob() {
        try {
            job.run();
        } catch (RuntimeException exception) {
            failures.increment();
            log.error("Job {} failed, the next run tries again", job.name(), exception);
        }
    }
}
