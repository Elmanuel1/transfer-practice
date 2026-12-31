package com.example.transfers.services.exchangerate

import com.example.transfers.clients.CacheResult
import com.example.transfers.clients.ExchangeRateCache
import com.example.transfers.config.ExchangeRateProperties
import com.example.transfers.exception.ExchangeRatesUnavailableException
import com.example.transfers.exception.MissingExchangeRateException
import com.example.transfers.models.exchangerate.ExchangeRate
import com.example.transfers.repositories.exchangerate.ExchangeRateRepository
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateServiceSpec extends Specification {

    static final Instant NOW = Instant.parse('2026-01-01T12:00:00Z')

    def exchangeRateRepository = Mock(ExchangeRateRepository)
    def cache = Mock(ExchangeRateCache)
    def exchangeRateService = new ExchangeRateServiceImpl(exchangeRateRepository, cache,
            new ExchangeRateProperties(Duration.ofSeconds(60), Duration.ofMinutes(10)))

    def "a cached rate is used without the database"() {
        when:
        def found = exchangeRateService.find(USD, EUR, NOW)

        then:
        found == 0.92
        1 * cache.find(USD, EUR) >> new CacheResult.Found(rate(0.92))
        0 * _
    }

    def "a rate that is #inCache in the cache comes from the database, and is cached"() {
        given:
        def newest = rate(0.95)

        when:
        def found = exchangeRateService.find(USD, EUR, NOW)

        then:
        found == 0.95
        1 * cache.find(USD, EUR) >> cached
        1 * exchangeRateRepository.findNewest(USD, EUR) >> Optional.of(newest)
        1 * cache.save(newest) >> new CacheResult.Done()

        where:
        inCache      | cached
        'not'        | new CacheResult.Missing()
        'too old'    | new CacheResult.Found(rate(0.92, 11))
        'unreadable' | new CacheResult.Unreadable(new NumberFormatException('abc'))
    }

    def "when the cache cannot be read, the rate comes from the database, and is not saved to the cache"() {
        when:
        def found = exchangeRateService.find(USD, EUR, NOW)

        then:
        found == 0.95
        1 * cache.find(USD, EUR) >> new CacheResult.Unavailable(new IllegalStateException('down'))
        1 * exchangeRateRepository.findNewest(USD, EUR) >> Optional.of(rate(0.95))
        0 * cache.save(_)
    }

    def "when the cache cannot be written, the rate still counts"() {
        given:
        cache.find(USD, EUR) >> new CacheResult.Missing()
        exchangeRateRepository.findNewest(USD, EUR) >> Optional.of(rate(0.95))

        when:
        def found = exchangeRateService.find(USD, EUR, NOW)

        then:
        found == 0.95
        1 * cache.save(_) >> new CacheResult.Unavailable(new IllegalStateException('down'))
    }

    def "a rate that is too old in the database is refused, and not cached"() {
        given:
        cache.find(USD, EUR) >> new CacheResult.Missing()
        exchangeRateRepository.findNewest(USD, EUR) >> Optional.of(rate(0.92, 11))

        when:
        exchangeRateService.find(USD, EUR, NOW)

        then:
        thrown(ExchangeRatesUnavailableException)
        0 * cache.save(_)
    }

    def "a pair without a rate is refused"() {
        given:
        cache.find(USD, EUR) >> new CacheResult.Missing()
        exchangeRateRepository.findNewest(USD, EUR) >> Optional.empty()

        when:
        exchangeRateService.find(USD, EUR, NOW)

        then:
        thrown(MissingExchangeRateException)
    }

    private static ExchangeRate rate(BigDecimal rate, int minutesAgo = 0) {
        new ExchangeRate(USD, EUR, rate, NOW.minusSeconds(60 * minutesAgo), NOW)
    }
}
