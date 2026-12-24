package com.example.transfers.config;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Every copy of the app gives the same job name and the same time between two runs. */
@RequiredArgsConstructor
public class RedisJobLease implements JobLease {

    private final StringRedisTemplate redis;
    private final String job;
    private final Duration every;

    @Override
    public Result take() {
        // Shorter than the time between two runs, so the copy that has it does not block its own next run.
        Duration length = every.multipliedBy(9).dividedBy(10);
        try {
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("job-lease:" + job, "taken", length))) {
                return new Result.Taken();
            }
            return new Result.HeldByAnotherCopy();
        } catch (DataAccessException exception) {
            return new Result.Unavailable(exception);
        }
    }
}
