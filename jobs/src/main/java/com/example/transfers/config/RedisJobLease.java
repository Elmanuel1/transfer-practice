package com.example.transfers.config;

import io.micrometer.core.instrument.Counter;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Every copy of the app gives the same job name and the same time between two runs. */
@Slf4j
public class RedisJobLease implements JobLease {

    private final StringRedisTemplate redis;
    private final String job;
    private final Duration length;
    private final WithoutRedis withoutRedis;
    private final Counter taken;
    private final Counter held;
    private final Counter redisDown;

    public RedisJobLease(StringRedisTemplate redis, Metrics metrics, String job, Duration every, WithoutRedis withoutRedis) {
        this.redis = redis;
        this.job = job;
        // Shorter than the time between two runs, so the copy that has it does not block its own next run. It is never
        // given back: a copy whose timer runs a little later would then run the job again.
        this.length = every.multipliedBy(9).dividedBy(10);
        this.withoutRedis = withoutRedis;
        String name = "job.turns";
        String description = "Times a copy of an app wanted to run a job, by what came of it";
        taken = metrics.counter(name, description, "job", job, "result", "taken");
        held = metrics.counter(name, description, "job", job, "result", "held-by-another-copy");
        redisDown = metrics.counter(name, description, "job", job, "result", "redis-down");
    }

    @Override
    public void run(Runnable work) {
        boolean mayRun;
        try {
            mayRun = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("job-lease:" + job, "taken", length));
            (mayRun ? taken : held).increment();
            log.debug("Job {}: this copy {} the lease", job, mayRun ? "has" : "does not have");
        } catch (DataAccessException exception) {
            mayRun = withoutRedis == WithoutRedis.RUN;
            redisDown.increment();
            log.warn("Job {}: Redis is down, so every copy does this: {}", job, withoutRedis, exception);
        }
        if (mayRun) {
            work.run();
        }
    }
}
