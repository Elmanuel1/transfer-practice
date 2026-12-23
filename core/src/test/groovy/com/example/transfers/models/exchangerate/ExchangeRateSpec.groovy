package com.example.transfers.models.exchangerate

import com.example.transfers.exception.ExchangeRatesUnavailableException
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateSpec extends Specification {

    static final Instant NOON = Instant.parse('2026-01-01T12:00:00Z')

    def "a rate of #rate is never used"() {
        when:
        new ExchangeRate(USD, EUR, rate, NOON, NOON)

        then:
        thrown(ExchangeRatesUnavailableException)

        where:
        rate << [0.0, -1.0, 0.9200000000000000001, 1000000.0, 1E+30]
    }

    def "a rate keeps up to 18 decimals, and zeros after them do not count: #rate"() {
        expect:
        new ExchangeRate(USD, EUR, rate, NOON, NOON).rate() == rate

        where:
        rate << [0.920000000000000001, 0.92000000000000000000, 999999.99]
    }

    def "with a limit of 10 minutes, #seconds seconds after it was published too old is #tooOld"() {
        expect:
        new ExchangeRate(USD, EUR, 0.92, NOON, NOON.plusSeconds(500)).isTooOldAt(NOON.plusSeconds(seconds), Duration.ofMinutes(10)) == tooOld

        where:
        seconds | tooOld
        600     | false
        601     | true
    }

    def "a rate that was published up to a minute after we fetched it is used, and a later one is not"() {
        when:
        new ExchangeRate(USD, EUR, 0.92, NOON.plusSeconds(60), NOON)

        then:
        noExceptionThrown()

        when:
        new ExchangeRate(USD, EUR, 0.92, NOON.plusSeconds(61), NOON)

        then:
        thrown(ExchangeRatesUnavailableException)
    }
}
