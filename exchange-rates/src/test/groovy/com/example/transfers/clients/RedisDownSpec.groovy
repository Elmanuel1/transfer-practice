package com.example.transfers.clients

import com.example.transfers.clients.ExchangeRateCache.Lookup
import com.example.transfers.config.ExchangeRateProperties
import com.example.transfers.models.exchangerate.ExchangeRate
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class RedisDownSpec extends Specification {

    // Nothing listens on port 1.
    @AutoCleanup('destroy')
    def connections = new LettuceConnectionFactory('localhost', 1)

    def rate = new ExchangeRate(USD, EUR, 0.92, Instant.now(), Instant.now())
    ExchangeRateCache cache

    def setup() {
        connections.afterPropertiesSet()
        connections.start()
        cache = new RedisExchangeRateCache(new StringRedisTemplate(connections),
                new ExchangeRateProperties(Duration.ofSeconds(60), Duration.ofMinutes(10)))
    }

    def "a lookup says that Redis is down, and why"() {
        when:
        def lookup = cache.find(USD, EUR)

        then:
        lookup instanceof Lookup.Unavailable
        lookup.cause() instanceof DataAccessException
    }

    def "a save does not fail, a delete does"() {
        when:
        cache.save(rate)

        then:
        noExceptionThrown()

        when:
        cache.deleteAll([rate])

        then:
        thrown(DataAccessException)
    }
}
