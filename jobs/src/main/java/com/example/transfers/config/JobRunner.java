package com.example.transfers.config;

import com.example.transfers.config.Job.WithoutRedis;
import io.micrometer.core.instrument.Counter;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Runs one job when this copy of the app gets the lease for it. */
@Slf4j
class JobRunner implements Runnable {

    private final StringRedisTemplate redis;
    private final Job job;
    private final Counter taken;
    private final Counter held;
    private final Counter redisDown;
    private final Counter failures;

    JobRunner(StringRedisTemplate redis, Metrics metrics, Job job) {
        this.redis = redis;
        this.job = job;
        String name = "job.turns";
        String description = "Times a copy of an app wanted to run a job, by what came of it";
        taken = metrics.counter(name, description, "job", job.name(), "result", "taken");
        held = metrics.counter(name, description, "job", job.name(), "result", "held-by-another-copy");
        redisDown = metrics.counter(name, description, "job", job.name(), "result", "redis-down");
        failures = metrics.counter("job.failures", "Runs of a job that failed", "job", job.name());
    }

    @Override
    public void run() {
        // Shorter than the time between two runs, so the copy that has it does not block its own next run. It is never
        // given back: a copy whose timer runs a little later would then run the job again.
        Duration length = job.every().multipliedBy(9).dividedBy(10);
        boolean mayRun;
        try {
            mayRun = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("job-lease:" + job.name(), "taken", length));
            (mayRun ? taken : held).increment();
        } catch (DataAccessException exception) {
            mayRun = job.withoutRedis() == WithoutRedis.RUN;
            redisDown.increment();
            log.warn("Job {}: Redis is down, so every copy does this: {}", job.name(), job.withoutRedis(), exception);
        }
        if (!mayRun) {
            return;
        }
        try {
            job.run();
        } catch (RuntimeException exception) {
            failures.increment();
            log.error("Job {} failed, the next run tries again", job.name(), exception);
        }
    }
}
