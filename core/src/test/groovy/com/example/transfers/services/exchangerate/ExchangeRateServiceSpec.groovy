package com.example.transfers.services.exchangerate

import com.example.transfers.clients.ExchangeRateCache
import com.example.transfers.config.ExchangeRateProperties
import com.example.transfers.database.Database
import com.example.transfers.exception.ExchangeRatesUnavailableException
import com.example.transfers.exception.MissingExchangeRateException
import com.example.transfers.models.exchangerate.ExchangeRate
import com.example.transfers.repositories.exchangerate.ExchangeRateRepository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateServiceSpec extends Specification {

    static final Instant NOW = Instant.parse('2026-01-01T12:00:00Z')

    def repository = Mock(ExchangeRateRepository)
    def cache = Mock(ExchangeRateCache)
    def service = new ExchangeRateServiceImpl(repository, cache,
            new Database(new TransactionTemplate(Stub(PlatformTransactionManager))),
            new ExchangeRateProperties(Duration.ofSeconds(60), Duration.ofMinutes(10)))

    def "a cached rate is used without the database"() {
        when:
        def found = service.find(USD, EUR, NOW)

        then:
        found == 0.92
        1 * cache.find(USD, EUR) >> Optional.of(rate(0.92))
        0 * _
    }

    def "a rate that is #inCache in the cache comes from the database, and is cached"() {
        given:
        def newest = rate(0.95)

        when:
        def found = service.find(USD, EUR, NOW)

        then:
        found == 0.95
        1 * cache.find(USD, EUR) >> Optional.ofNullable(cached)
        1 * repository.findNewest(USD, EUR) >> Optional.of(newest)
        1 * cache.save(newest)

        where:
        inCache   | cached
        'not'     | null
        'too old' | rate(0.92, 11)
    }

    def "a rate that is too old in the database is refused, and not cached"() {
        given:
        cache.find(USD, EUR) >> Optional.empty()
        repository.findNewest(USD, EUR) >> Optional.of(rate(0.92, 11))

        when:
        service.find(USD, EUR, NOW)

        then:
        thrown(ExchangeRatesUnavailableException)
        0 * cache.save(_)
    }

    def "a pair without a rate is refused"() {
        given:
        cache.find(USD, EUR) >> Optional.empty()
        repository.findNewest(USD, EUR) >> Optional.empty()

        when:
        service.find(USD, EUR, NOW)

        then:
        thrown(MissingExchangeRateException)
    }

    def "every rate is saved, and only a new or changed one is returned"() {
        given:
        def same = rate(0.920)
        def changed = new ExchangeRate(EUR, USD, 1.09, NOW)
        def first = new ExchangeRate(USD, CAD, 1.36, NOW)
        repository.findNewest(USD, EUR) >> Optional.of(rate(0.92, 1))
        repository.findNewest(EUR, USD) >> Optional.of(new ExchangeRate(EUR, USD, 1.08, NOW))
        repository.findNewest(USD, CAD) >> Optional.empty()

        when:
        def result = service.save([same, changed, first])

        then:
        1 * repository.insertAll(_, [same, changed, first])
        result == [changed, first]
    }

    private static ExchangeRate rate(BigDecimal rate, int minutesAgo = 0) {
        new ExchangeRate(USD, EUR, rate, NOW.minusSeconds(60 * minutesAgo))
    }
}
