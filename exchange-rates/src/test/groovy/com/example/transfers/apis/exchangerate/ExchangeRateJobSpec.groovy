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
    def job = new ExchangeRateJob(provider, rates, new ExchangeRateInvalidation(cache, metrics), metrics)

    def toEuro = new ExchangeRate(USD, EUR, 0.92, Instant.now())
    def toYen = new ExchangeRate(USD, JPY, 150, Instant.now())

    def "a changed rate is deleted from the cache after the save, the others stay"() {
        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> [toEuro, toYen]

        then:
        1 * rates.save([toEuro, toYen]) >> [toEuro]

        then:
        1 * cache.delete(USD, EUR)
        0 * cache._
        failures() == 0
    }

    def "a delete that fails once is tried again, and is no failure"() {
        given:
        provider.fetchAll(_) >> [toEuro]
        rates.save(_) >> [toEuro]
        def attempts = 0

        when:
        job.fetch()

        then:
        2 * cache.delete(USD, EUR) >> {
            if (++attempts == 1) {
                throw new RedisConnectionFailureException('down')
            }
        }
        failures() == 0
    }

    def "a delete that keeps failing is counted, and the next rate is still deleted"() {
        given:
        provider.fetchAll(_) >> [toEuro, toYen]
        rates.save(_) >> [toEuro, toYen]

        when:
        job.fetch()

        then:
        4 * cache.delete(USD, EUR) >> { throw new RedisConnectionFailureException('down') }
        1 * cache.delete(USD, JPY)
        failures() == 1
    }

    def "the age of the rates grows while #problem, and starts again after a save"() {
        given:
        metrics.saved(Instant.now().minusSeconds(600))

        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> { answer() }
        rates.save(_) >> []
        age() >= 600

        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> [toEuro]
        1 * rates.save(_) >> []
        age() < 10

        where:
        problem                    | answer
        'the provider fails'       | { throw new IllegalStateException('down') }
        'the provider has nothing' | { [] }
    }

    private double failures() {
        registry.get('exchange.rates.invalidation.failures').counter().count()
    }

    private double age() {
        registry.get('exchange.rates.age').timeGauge().value(TimeUnit.SECONDS)
    }
}
