package com.example.transfers.apis.exchangerate

import com.example.transfers.clients.CacheResult
import com.example.transfers.clients.ExchangeRateCache
import com.example.transfers.clients.ExchangeRateProvider
import com.example.transfers.config.RateSourceProperties
import com.example.transfers.config.Metrics
import com.example.transfers.exception.NoUsableExchangeRateException
import com.example.transfers.models.exchangerate.ExchangeRate
import com.example.transfers.services.exchangerate.ExchangeRateService
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateJobSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def source = new RateSourceProperties(Path.of('unused'), Duration.ofMinutes(1))
    def provider = Mock(ExchangeRateProvider)
    def exchangeRateService = Mock(ExchangeRateService)
    def cache = Mock(ExchangeRateCache)
    def job = new ExchangeRateJob(source, provider, exchangeRateService, cache, new Metrics(registry))

    def toEuro = new ExchangeRate(USD, EUR, 0.92, Instant.now(), Instant.now())
    def toYen = new ExchangeRate(USD, JPY, 150, Instant.now(), Instant.now())

    def "all rates are deleted from the cache in one go, after the save"() {
        when:
        job.run()

        then:
        1 * provider.fetchAll(_) >> [toEuro, toYen]

        then:
        1 * exchangeRateService.save([toEuro, toYen])

        then:
        1 * cache.deleteAll([toEuro, toYen]) >> new CacheResult.Done()
        failures() == 0
    }

    def "a failed delete is counted, and the next run tries again"() {
        given:
        provider.fetchAll(_) >> [toEuro]

        when:
        2.times { job.run() }

        then:
        2 * cache.deleteAll([toEuro]) >> new CacheResult.Unavailable(new IllegalStateException('down'))
        failures() == 2
    }

    def "when the save fails, the cache keeps the rates that are still the newest"() {
        given:
        provider.fetchAll(_) >> [toEuro]
        exchangeRateService.save(_) >> { throw new IllegalStateException('no database') }

        when:
        job.run()

        then:
        thrown(IllegalStateException)
        0 * cache._
    }

    def "while #problem the run fails and the age of the rates grows, until the next save"() {
        given:
        provider.fetchAll(_) >> [publishedAgo(600)] >> { answer() } >> [toEuro]
        job.run()

        when:
        job.run()

        then:
        thrown(error)
        age() >= 600

        when:
        job.run()

        then:
        age() < 10

        where:
        problem                    | answer                                      | error
        'the provider fails'       | { throw new IllegalStateException('down') } | IllegalStateException
        'the provider has nothing' | { [] }                                      | NoUsableExchangeRateException
    }

    def "after a restart no age is sent until a save, so old rates do not look new"() {
        given:
        provider.fetchAll(_) >> [] >> [publishedAgo(300)]

        when:
        job.run()

        then:
        thrown(NoUsableExchangeRateException)
        registry.find('exchange.rates.age').timeGauge() == null

        when:
        job.run()

        then:
        age() >= 300
    }

    def "the age is that of the oldest rate, also when it was fetched just now"() {
        given:
        provider.fetchAll(_) >> [toEuro, publishedAgo(300)]

        when:
        job.run()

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
