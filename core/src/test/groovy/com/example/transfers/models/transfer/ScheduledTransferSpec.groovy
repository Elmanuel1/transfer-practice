package com.example.transfers.models.transfer

import com.example.transfers.Samples
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import spock.lang.Specification

import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.*
import static com.example.transfers.models.ledger.LedgerTransactionKind.HOLD

class ScheduledTransferSpec extends Specification {

    static final Instant NOW = Instant.parse('2026-01-04T10:00:00Z')

    def "quoted at 0.92 with a limit of #limit%, a rate of #rate on the day: #next, received #received"() {
        when:
        def outcome = scheduled(limit).send(rate, NOW)
        def sent = outcome.transfer()

        then: "the bank gets it at once, and only the money that goes back waits for the ledger"
        [sent.class, sent.price().exchangeRate(), sent.price().receivedAmount()] == [next, used, received]
        sent instanceof BankTransfer.Pending || sent == new WaitingTransfer.Return(scheduled(limit), null, NOW)
        outcome.ledgerTransactions()*.kind() == held
        sent.price().fee() == 1
        sent.quote().price().exchangeRate() == 0.92

        where:
        limit | rate     | next                   | used   | received | held
        5     | 0.8924   | BankTransfer.Pending   | 0.8924 | 89.24    | [HOLD]
        5     | 0.874    | BankTransfer.Pending   | 0.874  | 87.40    | [HOLD]
        5     | 0.873999 | WaitingTransfer.Return | 0.92   | 92       | []
        5     | 1.50     | BankTransfer.Pending   | 1.50   | 150      | [HOLD]
        0     | 0.92     | BankTransfer.Pending   | 0.92   | 92       | [HOLD]
        0     | 0.919999 | WaitingTransfer.Return | 0.92   | 92       | []
        null  | 0.10     | BankTransfer.Pending   | 0.92   | 92       | []
    }

    def "inside, it waits with the rate of the day, and moves nothing yet"() {
        given:
        def transfer = scheduled(5, 100, EUR, 0.92, 92, new Counterparty.OurAccount('b'))

        when:
        def outcome = transfer.send(0.90, NOW)

        then:
        outcome.transfer() == new WaitingTransfer.DeliverInside(transfer, new Price(1.00, 0.90, 90.00, EUR), NOW)
        outcome.ledgerTransactions() == []
    }

    def "a limit changes nothing without a conversion"() {
        given:
        def transfer = scheduled(5, 100, USD, 1.0, 100)

        expect:
        !transfer.isRepriced()
        transfer.send(0.10, NOW).transfer().price() == transfer.price()
    }

    def "within the limit, but converted to less than one cent, the money goes back at the price of the quote"() {
        expect:
        with(scheduled(50, 0.01, EUR, 1.0, 0.01).send(0.99, NOW).transfer() as WaitingTransfer.Return) { price().receivedAmount() == 0.01 }
    }

    private static ScheduledTransfer scheduled(
            BigDecimal limit, BigDecimal amount = 100, Currency to = EUR, BigDecimal rate = 0.92, BigDecimal received = 92,
            Counterparty receiver = Samples.ADA) {
        def order = Samples.order('a', amount, receiver, to, LocalDate.parse('2026-01-04'), limit)
        new ScheduledTransfer('tr', Samples.quote(order, new Price(1.00, rate, received, to), receiver instanceof Counterparty.OurAccount ? null : Bank.PARTNER))
    }
}
