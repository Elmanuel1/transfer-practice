package com.example.transfers.config;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** Says which copy of the app runs a job. It ends by itself, so a copy that stops does not block the others. */
@RequiredArgsConstructor
class JobLease {

    // One step in Redis: between a check and a renewal, another copy could take it.
    private static final RedisScript<Boolean> RENEW_WHEN_OURS = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) end return 0",
            Boolean.class);

    private final StringRedisTemplate redis;
    private final Job job;
    private final String owner = UUID.randomUUID().toString();

    boolean take() {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(), owner, length()));
    }

    /** False when it ended, or when another copy has it. */
    boolean renew() {
        return Boolean.TRUE.equals(redis.execute(
                RENEW_WHEN_OURS, List.of(key()), owner, String.valueOf(length().toMillis())));
    }

    /**
     * Shorter than the time between two runs, so the copy that has it does not block its own next run. It is never given
     * back: a copy whose timer runs a little later would then run the job again.
     */
    Duration length() {
        return job.every().multipliedBy(9).dividedBy(10);
    }

    private String key() {
        return "job-lease:" + job.name();
    }
}
