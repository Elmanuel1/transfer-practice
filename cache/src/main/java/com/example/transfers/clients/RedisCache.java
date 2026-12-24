package com.example.transfers.clients;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

@RequiredArgsConstructor
class RedisCache<T> implements Cache<T> {

    private static final RetryTemplate RETRY = new RetryTemplate(RetryPolicy.builder()
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .multiplier(2)
            .build());

    private final StringRedisTemplate redis;
    private final String name;
    private final Duration keepFor;
    private final CacheFormat<T> format;

    @Override
    public CacheResult.Read<T> find(String key) {
        @Nullable String text;
        try {
            text = redis.opsForValue().get(fullKey(key));
        } catch (DataAccessException exception) {
            return new CacheResult.Unavailable<>(exception);
        }
        if (text == null) {
            return new CacheResult.Missing<>();
        }
        try {
            return new CacheResult.Found<>(format.read(text));
        } catch (RuntimeException exception) {
            return new CacheResult.Unreadable<>(exception);
        }
    }

    @Override
    public CacheResult.Write save(String key, T value) {
        try {
            redis.opsForValue().set(fullKey(key), format.write(value), keepFor);
            return new CacheResult.Done();
        } catch (DataAccessException exception) {
            return new CacheResult.Unavailable<>(exception);
        }
    }

    @Override
    public CacheResult.Write deleteAll(List<String> keys) {
        List<String> fullKeys = keys.stream().map(this::fullKey).toList();
        try {
            RETRY.invoke(() -> redis.delete(fullKeys));
            return new CacheResult.Done();
        } catch (DataAccessException exception) {
            return new CacheResult.Unavailable<>(exception);
        }
    }

    private String fullKey(String key) {
        return name + ":" + key;
    }
}
