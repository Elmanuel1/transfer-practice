package com.example.transfers.clients;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Creates one cache per kind of value. */
@Component
@RequiredArgsConstructor
public class CacheFactory {

    private final StringRedisTemplate redis;

    /** The name comes before each key, so it is different for every cache in the same Redis. */
    public <T> Cache<T> create(String name, Duration keepFor, CacheFormat<T> format) {
        return new RedisCache<>(redis, name, keepFor, format);
    }
}
