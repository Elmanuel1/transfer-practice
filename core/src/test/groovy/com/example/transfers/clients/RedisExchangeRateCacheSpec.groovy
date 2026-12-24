package com.example.transfers.clients

import com.example.transfers.config.ExchangeRateProperties
import com.example.transfers.models.exchangerate.ExchangeRate
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.ValueOperations
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class RedisExchangeRateCacheSpec extends Specification {

    static final PROPERTIES = new ExchangeRateProperties(Duration.ofSeconds(60), Duration.ofMinutes(10))

    // Nothing listens on port 1.
    @AutoCleanup('destroy')
    def connections = new LettuceConnectionFactory('localhost', 1)

    def rate = new ExchangeRate(USD, EUR, 0.92, Instant.now(), Instant.now())
    ExchangeRateCache cache

    def setup() {
        connections.afterPropertiesSet()
        connections.start()
        cache = new RedisExchangeRateCache(new StringRedisTemplate(connections),
                PROPERTIES)
    }

    def "a lookup says that Redis is down, and why"() {
        when:
        def lookup = cache.find(USD, EUR)

        then:
        lookup instanceof CacheResult.Unavailable
        lookup.cause() instanceof DataAccessException
    }

    def "a save and a delete say it too"() {
        expect:
        cache.save(rate) instanceof CacheResult.Unavailable
        cache.deleteAll([rate]) instanceof CacheResult.Unavailable
    }

    def "a copy of #value is unreadable, and Redis is not down"() {
        given:
        def redis = Stub(StringRedisTemplate) {
            opsForValue() >> Stub(ValueOperations) { get('exchange-rate:USD:EUR') >> value }
        }

        expect:
        new RedisExchangeRateCache(redis, PROPERTIES).find(USD, EUR) instanceof CacheResult.Unreadable

        where:
        value << ['', 'abc', '0.92', '0.92 today now', '0 2026-01-01T12:00:00Z 2026-01-01T12:00:00Z']
    }

    def "a delete that works after #failures failures is #result.simpleName"() {
        given:
        def attempts = 0
        def redis = Stub(StringRedisTemplate) {
            delete(['exchange-rate:USD:EUR']) >> {
                if (++attempts <= failures) {
                    throw new RedisConnectionFailureException('down')
                }
                1L
            }
        }

        expect:
        result.isInstance(new RedisExchangeRateCache(redis, PROPERTIES).deleteAll([rate]))
        attempts == tries

        where:
        failures || tries | result
        0        || 1     | CacheResult.Done
        1        || 2     | CacheResult.Done
        4        || 4     | CacheResult.Unavailable
    }
}
