package com.example.transfers.clients;

import com.example.transfers.config.RateSourceProperties;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RedisFetchLease implements FetchLease {

    private final StringRedisTemplate redis;
    private final RateSourceProperties source;

    @Override
    public Result take() {
        // Shorter than the time between two fetches, so the copy that has it does not block its own next fetch.
        Duration length = source.fetchEvery().multipliedBy(9).dividedBy(10);
        try {
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("exchange-rates:fetch-lease", "taken", length))) {
                return new Result.Taken();
            }
            return new Result.HeldByAnotherCopy();
        } catch (DataAccessException exception) {
            return new Result.Unavailable(exception);
        }
    }
}
