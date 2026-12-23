package com.example.transfers.apis.exchangerate

import com.example.transfers.clients.FetchLease
import com.example.transfers.clients.RedisFetchLease
import com.example.transfers.config.RateSourceProperties
import com.example.transfers.exception.ExchangeRatesUnavailableException
import com.example.transfers.models.exchangerate.ExchangeRate
import com.example.transfers.services.exchangerate.ExchangeRateService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Requires
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

// Runs in CI, and here when TEST_REDIS_URL has the address of a Redis.
@Requires({ env.TEST_REDIS_URL })
@SpringBootTest(properties = 'exchange-rates.fetch-every=1h')
class RedisSpec extends Specification {

    static final File RATES = File.createTempFile('rates', '.properties')

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        RATES.text = 'USD.EUR=0.92'
        registry.add('exchange-rates.file') { RATES.toString() }
        registry.add('spring.data.redis.url') { System.getenv('TEST_REDIS_URL') }
    }

    def cleanupSpec() {
        RATES.delete()
    }

    @Autowired
    ExchangeRateService rates

    @Autowired
    ExchangeRateJob job

    @Autowired
    FetchLease lease

    @Autowired
    StringRedisTemplate redis

    @Autowired
    JdbcClient jdbc

    def "a rate is cached for a minute, and a changed one counts at once"() {
        given:
        fetchInTheNextTurn()

        expect:
        rates.find(USD, EUR, Instant.now()) == 0.92
        redis.getExpire('exchange-rate:USD:EUR') in 50L..60L

        when: "the database loses the rate, the cache still has it"
        jdbc.sql('DELETE FROM exchange_rates').update()

        then:
        rates.find(USD, EUR, Instant.now()) == 0.92

        when:
        RATES.text = 'USD.EUR=0.95'
        fetchInTheNextTurn()

        then:
        !redis.hasKey('exchange-rate:USD:EUR')
        rates.find(USD, EUR, Instant.now()) == 0.95
    }

    def "a rate that the provider published earlier does not replace a newer one, and its time stays in the cache"() {
        given:
        def now = Instant.now()

        when:
        rates.save([new ExchangeRate(EUR, JPY, 160, now, now)])
        rates.save([new ExchangeRate(EUR, JPY, 150, now.minusSeconds(60), now)])

        then: "first from the database, then from Redis"
        2.times { assert rates.find(EUR, JPY, now) == 160 }

        when:
        rates.find(EUR, JPY, now.plusSeconds(601))

        then:
        thrown(ExchangeRatesUnavailableException)
    }

    def "of two copies one gets the lease, and it ends before the next fetch"() {
        given:
        redis.delete('exchange-rates:fetch-lease')
        def otherCopy = new RedisFetchLease(redis, new RateSourceProperties(RATES.toPath(), Duration.ofHours(1)))

        when: "both ask at the same moment, many times"
        def answers = (1..40).toList().parallelStream()
                .map { (it % 2 ? lease : otherCopy).take() }
                .toList()

        then:
        answers.count { it instanceof FetchLease.Result.Taken } == 1
        answers.count { it instanceof FetchLease.Result.HeldByAnotherCopy } == 39
        redis.getExpire('exchange-rates:fetch-lease') in 3200L..3240L
    }

    private void fetchInTheNextTurn() {
        redis.delete('exchange-rates:fetch-lease')
        job.fetch()
    }
}
