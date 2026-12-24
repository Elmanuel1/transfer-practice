package com.example.transfers.models.quote

import com.example.transfers.Samples
import com.example.transfers.exception.PaymentDateNotAllowedException
import com.example.transfers.exception.TooManyDecimalsException
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.*

class TransferOrderSpec extends Specification {

    static final Instant NOW = Instant.parse('2026-01-01T23:59:59Z')

    def "a payment date of #date becomes #paid"() {
        expect:
        order(date).completed(rules(30, null), NOW).paymentDate() == LocalDate.parse(paid)

        where:
        date         | paid
        null         | '2026-01-01'
        '2026-01-01' | '2026-01-01'
        '2026-01-31' | '2026-01-31'
    }

    def "a repeat without a date matches, also on a later day, and one with another date does not"() {
        given:
        def first = order(null).completed(rules(30, null), NOW)

        expect:
        first.isRepeatedBy(order(null))
        first.isRepeatedBy(order('2026-01-01'))
        !first.isRepeatedBy(order('2026-01-02'))
    }

    def "with a limit of #limit days, a payment date of #date is #result"() {
        given:
        def rules = rules(limit, null)
        def order = Samples.order('a', 100, Samples.ADA, null, LocalDate.parse(date))

        when:
        def refused = false
        try {
            order.completed(rules, NOW)
        } catch (PaymentDateNotAllowedException ignored) {
            refused = true
        }

        then:
        refused == (result == 'refused')

        where:
        limit | date               | result
        30    | '2025-12-31'       | 'refused'
        30    | '2026-01-01'       | 'accepted'
        30    | '2026-01-31'       | 'accepted'
        30    | '2026-02-01'       | 'refused'
        0     | '2026-01-01'       | 'accepted'
        0     | '2026-01-02'       | 'refused'
        30    | '+999999999-12-31' | 'refused'
    }

    def "the currency of one of our accounts is not guessed before the account is known"() {
        when:
        Samples.order('a', 100, new Counterparty.OurAccount('b')).payoutCurrency()

        then:
        thrown(NullPointerException)
    }

    def "an amount with a huge number of decimals is refused with a short message"() {
        when:
        Samples.order('a', new BigDecimal('1E-1000000000'))

        then:
        def refused = thrown(TooManyDecimalsException)
        refused.message.endsWith('so 1E-1000000000 is not an amount')
    }

    def "asked for #asked% with #days days ahead to #to and a default of #standard%, the limit is #limit"() {
        given:
        def rules = rules(30, standard)
        def order = Samples.order('a', 100, Samples.ADA, to, LocalDate.parse('2026-01-01').plusDays(days), asked)

        expect:
        order.completed(rules, NOW).maxRateChangePercent() == limit

        where:
        asked | days | to  | standard | limit
        null  | 3    | EUR | null     | null
        null  | 3    | EUR | 5.0      | 5.0
        2.5   | 3    | EUR | 5.0      | 2.5
        2.5   | 3    | EUR | null     | 2.5
        null  | 0    | EUR | 5.0      | null
        null  | 3    | USD | 5.0      | null
    }

    private static TransferRules rules(int maxDaysAhead, BigDecimal defaultLimit) {
        new TransferRules(0.01, Duration.ofSeconds(30), maxDaysAhead, defaultLimit)
    }

    private static TransferOrder order(String date) {
        Samples.order('acc', 100, Samples.ADA, null, date ? LocalDate.parse(date) : null)
    }
}
