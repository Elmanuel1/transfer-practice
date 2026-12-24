package com.example.transfers.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(RateSourceProperties.class)
class FetchingConfig {

    @Bean
    JobLease fetchLease(StringRedisTemplate redis, Metrics metrics, RateSourceProperties source) {
        // Fetching twice does no harm. Not fetching would stop the quotes.
        return new RedisJobLease(redis, metrics, "exchange-rates", source.fetchEvery(), JobLease.WithoutRedis.RUN);
    }
}
