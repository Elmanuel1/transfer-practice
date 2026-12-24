package com.example.transfers.clients

import com.example.transfers.models.exchangerate.ExchangeRate
import spock.lang.Specification

import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class ExchangeRateFormatSpec extends Specification {

    def format = new ExchangeRateFormat()

    def "a rate of #rate is the same after it was written and read"() {
        given:
        def written = new ExchangeRate(USD, EUR, rate, Instant.parse('2026-01-01T12:00:00.123456Z'), Instant.parse('2026-01-01T12:00:01Z'))

        expect:
        format.read(format.write(written)) == written

        where:
        rate << [0.92, 0.000000000000000001, 150]
    }

    def "a text of '#text' is not a rate"() {
        when:
        format.read(text)

        then:
        thrown(RuntimeException)

        where:
        text << ['', 'USD EUR 0.92', 'USD XXX 0.92 2026-01-01T12:00:00Z 2026-01-01T12:00:00Z', 'USD EUR 0.92 today now',
                 'USD EUR 0 2026-01-01T12:00:00Z 2026-01-01T12:00:00Z']
    }
}
