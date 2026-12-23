package com.example.transfers.apis.exchangerate

import com.example.transfers.clients.ExchangeRateCache
import com.example.transfers.clients.ExchangeRateProvider
import com.example.transfers.models.exchangerate.ExchangeRate
import com.example.transfers.services.exchangerate.ExchangeRateService
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.data.redis.RedisConnectionFailureException
import spock.lang.Specification

import java.time.Instant
import java.util.concurrent.TimeUnit

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateJobSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def metrics = new ExchangeRateMetrics(registry)
    def provider = Mock(ExchangeRateProvider)
    def rates = Mock(ExchangeRateService)
    def cache = Mock(ExchangeRateCache)
    def job = new ExchangeRateJob(provider, rates, cache, metrics)

    def toEuro = new ExchangeRate(USD, EUR, 0.92, Instant.now(), Instant.now())
    def toYen = new ExchangeRate(USD, JPY, 150, Instant.now(), Instant.now())

    def "all rates are deleted from the cache in one go, after the save"() {
        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> [toEuro, toYen]

        then:
        1 * rates.save([toEuro, toYen])

        then:
        1 * cache.deleteAll([toEuro, toYen])
        failures() == 0
    }

    def "a delete that fails once is tried again, and is no failure"() {
        given:
        provider.fetchAll(_) >> [toEuro]
        def attempts = 0

        when:
        job.fetch()

        then:
        2 * cache.deleteAll([toEuro]) >> {
            if (++attempts == 1) {
                throw new RedisConnectionFailureException('down')
            }
        }
        failures() == 0
    }

    def "a delete that keeps failing is counted, and the next run tries again"() {
        given:
        provider.fetchAll(_) >> [toEuro]

        when:
        2.times { job.fetch() }

        then:
        8 * cache.deleteAll([toEuro]) >> { throw new RedisConnectionFailureException('down') }
        failures() == 2
    }

    def "when the save fails, the cache keeps the rates that are still the newest"() {
        given:
        provider.fetchAll(_) >> [toEuro]
        rates.save(_) >> { throw new IllegalStateException('no database') }

        when:
        job.fetch()

        then:
        0 * cache._
    }

    def "the age of the rates grows while #problem, and starts again after a save"() {
        given:
        metrics.saved([publishedAgo(600)])

        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> { answer() }
        age() >= 600

        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> [toEuro]
        1 * rates.save(_)
        age() < 10

        where:
        problem                    | answer
        'the provider fails'       | { throw new IllegalStateException('down') }
        'the provider has nothing' | { [] }
    }

    def "the age is that of the oldest rate, also when it was fetched just now"() {
        given:
        provider.fetchAll(_) >> [toEuro, publishedAgo(300)]

        when:
        job.fetch()

        then:
        age() >= 300
        age() < 310
    }

    private static ExchangeRate publishedAgo(int seconds) {
        new ExchangeRate(USD, CAD, 1.36, Instant.now().minusSeconds(seconds), Instant.now())
    }

    private double failures() {
        registry.get('exchange.rates.invalidation.failures').counter().count()
    }

    private double age() {
        registry.get('exchange.rates.age').timeGauge().value(TimeUnit.SECONDS)
    }
}
