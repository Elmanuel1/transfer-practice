package com.example.transfers.apis.exchangerate

import com.example.transfers.clients.CacheResult
import com.example.transfers.clients.ExchangeRateCache
import com.example.transfers.clients.ExchangeRateProvider
import com.example.transfers.clients.FetchLease
import com.example.transfers.config.Metrics
import com.example.transfers.models.exchangerate.ExchangeRate
import com.example.transfers.services.exchangerate.ExchangeRateService
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification

import java.time.Instant
import java.util.concurrent.TimeUnit

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateJobSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def lease = Mock(FetchLease) {
        take() >> new FetchLease.Result.Taken()
    }
    def provider = Mock(ExchangeRateProvider)
    def rates = Mock(ExchangeRateService)
    def cache = Mock(ExchangeRateCache)
    def job = new ExchangeRateJob(lease, provider, rates, cache, new Metrics(registry))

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
        1 * cache.deleteAll([toEuro, toYen]) >> new CacheResult.Done()
        failures() == 0
        failedFetches() == 0
    }

    def "a copy that does not get the lease fetches nothing"() {
        when:
        job.fetch()

        then:
        1 * lease.take() >> new FetchLease.Result.HeldByAnotherCopy()
        0 * provider._
        0 * rates._
        0 * cache._
        failedFetches() == 0
    }

    def "without Redis it fetches anyway"() {
        when:
        job.fetch()

        then:
        1 * lease.take() >> new FetchLease.Result.Unavailable(new IllegalStateException('down'))
        1 * provider.fetchAll(_) >> [toEuro]
        1 * rates.save([toEuro])
    }

    def "a failed delete is counted, and the next run tries again"() {
        given:
        provider.fetchAll(_) >> [toEuro]

        when:
        2.times { job.fetch() }

        then:
        2 * cache.deleteAll([toEuro]) >> new CacheResult.Unavailable(new IllegalStateException('down'))
        failures() == 2
        failedFetches() == 0
    }

    def "when the save fails, the cache keeps the rates that are still the newest"() {
        given:
        provider.fetchAll(_) >> [toEuro]
        rates.save(_) >> { throw new IllegalStateException('no database') }

        when:
        job.fetch()

        then:
        0 * cache._
        failedFetches() == 1
    }

    def "while #problem the failure is counted and the age of the rates grows, until the next save"() {
        when:
        2.times { job.fetch() }

        then:
        2 * provider.fetchAll(_) >> [publishedAgo(600)] >> { answer() }
        age() >= 600
        failedFetches() == 1

        when:
        job.fetch()

        then:
        1 * provider.fetchAll(_) >> [toEuro]
        1 * rates.save(_)
        age() < 10
        failedFetches() == 1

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

    private double failedFetches() {
        registry.get('exchange.rates.fetch.failures').counter().count()
    }

    private double age() {
        registry.get('exchange.rates.age').timeGauge().value(TimeUnit.SECONDS)
    }
}
