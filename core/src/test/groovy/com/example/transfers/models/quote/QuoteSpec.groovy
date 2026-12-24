package com.example.transfers.models.quote

import com.example.transfers.Samples
import com.example.transfers.exception.IdempotencyKeyReusedException
import com.example.transfers.models.bank.Bank
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import spock.lang.Specification

import static com.example.transfers.models.currency.Currency.*

class QuoteSpec extends Specification {

    static final Instant NOW = Instant.parse('2026-01-01T23:59:59Z')
    static final TransferRules RULES = new TransferRules(0.01, Duration.ofSeconds(30), 30, 5.0)

    def "a repeat with the same date, currency and limit returns the quote: #received, #date, #limit"() {
        given:
        def quote = quote(order(received, date, limit))

        expect:
        quote.replayFor(order(received, date, limit)).is(quote)

        where:
        received | date         | limit
        null     | null         | null
        EUR      | '2026-01-04' | null
        EUR      | '2026-01-04' | 2.5
        USD      | '2026-01-01' | 5.0
    }

    def "a repeat with #received, #date and #limit is another body than EUR, 2026-01-04 and 5%"() {
        when:
        quote(order(EUR, '2026-01-04', 5.0)).replayFor(order(received, date, limit))

        then:
        thrown(IdempotencyKeyReusedException)

        where:
        received | date         | limit
        null     | '2026-01-04' | 5.0
        USD      | '2026-01-04' | 5.0
        EUR      | null         | 5.0
        EUR      | '2026-01-05' | 5.0
        EUR      | '2026-01-04' | null
        EUR      | '2026-01-04' | 6.0
    }

    def "a repeat that names what we filled in is another body: #received, #date, #limit"() {
        given:
        def quote = quote(order(askedCurrency, askedDate, null))

        expect:
        quote.order().with { [it.receivedCurrency(), it.paymentDate().toString(), it.maxRateChangePercent()] } == filledIn

        when:
        quote.replayFor(order(received, date, limit))

        then:
        thrown(IdempotencyKeyReusedException)

        where:
        askedCurrency | askedDate    | received | date         | limit | filledIn
        null          | '2026-01-04' | USD      | '2026-01-04' | null  | [USD, '2026-01-04', null]
        EUR           | null         | EUR      | '2026-01-01' | null  | [EUR, '2026-01-01', null]
        EUR           | '2026-01-04' | EUR      | '2026-01-04' | 5.0   | [EUR, '2026-01-04', 5.0]
    }

    def "a quote restored from its row knows what was omitted: #received, #date, #limit"() {
        given:
        def quote = quote(order(received, date, limit))

        expect:
        QuoteRow.from(quote).toQuote() == quote

        where:
        received | date         | limit
        null     | null         | null
        EUR      | null         | 5.0
        EUR      | '2026-01-04' | 5.0
    }

    def "an older quote does not know that we filled in the date, so a repeat without one is refused"() {
        given:
        def complete = order(EUR, null, 5.0).completed(RULES, NOW)
        def older = Samples.quote(complete, Price.of(complete, 1.0, RULES.feeRate()))

        expect:
        older.replayFor(complete).is(older)

        when:
        older.replayFor(order(EUR, null, 5.0))

        then:
        thrown(IdempotencyKeyReusedException)
    }

    private static Quote quote(TransferOrder asked) {
        def complete = asked.completed(RULES, NOW)
        new Quote('qt', 'key', Bank.PARTNER, complete, asked.omittedFields(), Price.of(complete, 1.0, RULES.feeRate()), NOW)
    }

    private static TransferOrder order(received, String date, BigDecimal limit) {
        Samples.order('acc', 100, Samples.ADA, received, date ? LocalDate.parse(date) : null, limit)
    }
}
