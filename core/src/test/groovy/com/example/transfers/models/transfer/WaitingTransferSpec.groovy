package com.example.transfers.models.transfer

import com.example.transfers.Samples
import com.example.transfers.exception.BankEventNotApplicableException
import com.example.transfers.exception.TransferNotFoundException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.models.quote.QuoteRow
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.*
import static com.example.transfers.models.ledger.LedgerTransactionKind.*
import static com.example.transfers.models.transfer.TransferStatus.*

class WaitingTransferSpec extends Specification {

    static final Instant SINCE = Instant.parse('2026-01-04T10:00:00Z')
    static final Instant NOW = SINCE + Duration.ofMinutes(1)
    static final Price QUOTED = new Price(1.00, 0.92, 92, EUR)
    static final Price OF_THE_DAY = new Price(1.00, 0.90, 90, EUR)
    static final Quote INSIDE = quote(new Counterparty.OurAccount('acc_b'), null)
    static final Quote OUTSIDE = quote(Samples.ADA, Bank.PARTNER)

    static final Map<String, WaitingTransfer> WAITING = [
            'PENDING PAY'                      : new WaitingTransfer.Pay(new CompletedTransfer('tr', INSIDE, QUOTED), SINCE),
            'PENDING SEND'                     : new WaitingTransfer.Send(new BankTransfer.Pending('tr', OUTSIDE, QUOTED), SINCE),
            'SCHEDULED SEND, inside'           : new WaitingTransfer.Send(new ScheduledTransfer('tr', INSIDE), SINCE),
            'SCHEDULED SEND, through a bank'   : new WaitingTransfer.Send(new ScheduledTransfer('tr', OUTSIDE), SINCE),
            'SCHEDULED DELIVER'                : new WaitingTransfer.Deliver(new ScheduledTransfer('tr', INSIDE), OF_THE_DAY, SINCE),
            'SCHEDULED RETURN, inside'         : new WaitingTransfer.Return(new ScheduledTransfer('tr', INSIDE), null, SINCE),
            'SCHEDULED RETURN, through a bank' : new WaitingTransfer.Return(new ScheduledTransfer('tr', OUTSIDE), null, SINCE),
            'PENDING DELIVER'                  : new WaitingTransfer.Deliver(new BankTransfer.Pending('tr', OUTSIDE, OF_THE_DAY), OF_THE_DAY, SINCE),
            'PENDING DELIVER, early return'    : new WaitingTransfer.Deliver(new BankTransfer.ReturnedEarly('tr', OUTSIDE, OF_THE_DAY, 'AC04'), OF_THE_DAY, SINCE),
            'PENDING RETURN'                   : new WaitingTransfer.Return(new BankTransfer.Pending('tr', OUTSIDE, OF_THE_DAY), 'AC04', SINCE),
            'SETTLED RETURN'                   : new WaitingTransfer.Return(new BankTransfer.Settled('tr', OUTSIDE, OF_THE_DAY), 'AC04', SINCE),
    ]

    def "#name becomes #status when the ledger recorded it, with #kinds"() {
        given:
        def waiting = WAITING[name]

        when:
        def outcome = waiting.recorded(NOW)

        then:
        name.startsWith("${waiting.status()} ${waiting.request()}")
        outcome.transfer().status() == status
        outcome.transfer().price() == price
        outcome.ledgerTransactions()*.kind() as Set == kinds as Set
        outcome.ledgerTransactions()*.entries().flatten()*.amount().sum() == 0

        where:
        name                               | status    | price      | kinds
        'PENDING PAY'                      | COMPLETED | QUOTED     | [MOVE]
        'PENDING SEND'                     | PENDING   | QUOTED     | [HOLD]
        'SCHEDULED SEND, inside'           | SCHEDULED | QUOTED     | [HOLD]
        'SCHEDULED SEND, through a bank'   | SCHEDULED | QUOTED     | [HOLD]
        'SCHEDULED DELIVER'                | COMPLETED | OF_THE_DAY | [CANCEL, MOVE]
        'SCHEDULED RETURN, inside'         | CANCELLED | QUOTED     | [CANCEL]
        'SCHEDULED RETURN, through a bank' | CANCELLED | QUOTED     | [CANCEL]
        'PENDING DELIVER'                  | SETTLED   | OF_THE_DAY | [POST]
        'PENDING DELIVER, early return'    | SETTLED   | OF_THE_DAY | [POST]
        'PENDING RETURN'                   | REJECTED  | OF_THE_DAY | [CANCEL]
        'SETTLED RETURN'                   | RETURNED  | OF_THE_DAY | [REVERSE]
    }

    def "only an early return waits again, from now on, and gives the money back with the reason of the bank"() {
        expect:
        WAITING.findAll { it.value.recorded(NOW).transfer() instanceof WaitingTransfer }.keySet() == ['PENDING DELIVER, early return'] as Set

        when:
        def next = WAITING['PENDING DELIVER, early return'].recorded(NOW).transfer()

        then:
        next == new WaitingTransfer.Return(new BankTransfer.Settled('tr', OUTSIDE, OF_THE_DAY), 'AC04', NOW)
        next.recorded(NOW).transfer() == new BankTransfer.Returned('tr', OUTSIDE, OF_THE_DAY, 'AC04')
    }

    def "only a first request can be refused, and then #name is REJECTED and moves nothing"() {
        expect:
        WAITING.findAll { it.value instanceof WaitingTransfer.FirstRequest }.keySet() ==
                ['PENDING PAY', 'PENDING SEND', 'SCHEDULED SEND, inside', 'SCHEDULED SEND, through a bank'] as Set

        when:
        def outcome = WAITING[name].refused('AM04')

        then:
        outcome.transfer() == new BankTransfer.Rejected('tr', quote, QUOTED, 'AM04')
        outcome.ledgerTransactions() == []

        where:
        name                             | quote
        'PENDING PAY'                    | INSIDE
        'PENDING SEND'                   | OUTSIDE
        'SCHEDULED SEND, inside'         | INSIDE
        'SCHEDULED SEND, through a bank' | OUTSIDE
    }

    def "#name, restored from its row, is the same and gives the same ledger transactions"() {
        given:
        def waiting = WAITING[name]

        when:
        def restored = TransferRow.from(waiting).toTransfer(QuoteRow.from(waiting.quote()).toQuote())

        then:
        restored == waiting
        restored.recorded(NOW) == waiting.recorded(NOW)

        where:
        name << WAITING.keySet()
    }

    def "#name changes the balances of #accounts"() {
        expect:
        WAITING[name].accountBalances().collect { [it.accountId(), it.currency()] } == accounts

        where:
        name                            | accounts
        'PENDING PAY'                   | [['acc_a', USD], ['acc_b', EUR]]
        'SCHEDULED SEND, inside'        | [['acc_a', USD]]
        'SCHEDULED DELIVER'             | [['acc_a', USD], ['acc_b', EUR]]
        'SCHEDULED RETURN, inside'      | [['acc_a', USD]]
        'PENDING DELIVER, early return' | [['acc_a', USD]]
    }

    def "a waiting PAY credits the receiver what the quote says"() {
        expect:
        WAITING['PENDING PAY'].recorded(NOW).ledgerTransactions()*.entries().flatten()
                .findAll { it.accountId() == 'acc_b' }*.amount() == [92]
    }

    def "a bank that reports on #name gets #refusal"() {
        when:
        WAITING[name].sentThrough(Bank.PARTNER).apply(event, null)

        then:
        thrown(refusal)

        when:
        WAITING[name].sentThrough(Bank.NORTH)

        then:
        thrown(TransferNotFoundException)

        where:
        [name, event] << [WAITING.keySet(), BankEventType.values()].combinations()
        refusal = name == 'PENDING PAY' || name.startsWith('SCHEDULED') ? TransferNotFoundException : BankEventNotApplicableException
    }

    private static Quote quote(Counterparty receiver, Bank bank) {
        Samples.quote(Samples.order('acc_a', 100, receiver, EUR, LocalDate.of(2026, 1, 4), 5), QUOTED, bank)
    }
}
