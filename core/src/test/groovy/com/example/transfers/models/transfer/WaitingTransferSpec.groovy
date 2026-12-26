package com.example.transfers.models.transfer

import com.example.transfers.Samples
import com.example.transfers.exception.BankEventNotApplicableException
import com.example.transfers.exception.BankEventTooEarlyException
import com.example.transfers.exception.TransferNotFoundException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.ledger.LedgerTransaction
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.models.quote.QuoteRow
import com.example.transfers.models.transfer.FirstRequest.Pay
import com.example.transfers.models.transfer.FirstRequest.Send
import com.example.transfers.models.transfer.WaitingTransfer.Deliver
import com.example.transfers.models.transfer.WaitingTransfer.DeliverInside
import com.example.transfers.models.transfer.WaitingTransfer.Return
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.*
import static com.example.transfers.models.transfer.TransferStatus.*

class WaitingTransferSpec extends Specification {

    static final Instant SINCE = Instant.parse('2026-01-04T10:00:00Z')
    static final Instant NOW = SINCE + Duration.ofMinutes(1)

    // 100 USD with a fee of 1, for 92 EUR. With a rate limit, the receiver gets 90 at the rate of the payment date.
    static final Price QUOTED = new Price(1.00, 0.92, 92, EUR)
    static final Price OF_THE_DAY = new Price(1.00, 0.90, 90, EUR)
    static final Quote INSIDE = quote(new Counterparty.OurAccount('acc_b'), null, null)
    static final Quote INSIDE_LIMITED = quote(new Counterparty.OurAccount('acc_b'), null, 5)
    static final Quote OUTSIDE = quote(Samples.ADA, Bank.PARTNER, null)
    static final Quote OUTSIDE_LIMITED = quote(Samples.ADA, Bank.PARTNER, 5)

    static final Map<String, WaitingTransfer> WAITING = [
            'PENDING PAY'                             : new Pay(new CompletedTransfer('tr', INSIDE, QUOTED), SINCE),
            'PENDING SEND'                            : new Send(pending(OUTSIDE, QUOTED), SINCE),
            'SCHEDULED SEND inside'                   : new Send(new ScheduledTransfer('tr', INSIDE), SINCE),
            'SCHEDULED SEND inside with a limit'      : new Send(new ScheduledTransfer('tr', INSIDE_LIMITED), SINCE),
            'SCHEDULED SEND through a bank'           : new Send(new ScheduledTransfer('tr', OUTSIDE), SINCE),
            'SCHEDULED SEND through a bank with a limit': new Send(new ScheduledTransfer('tr', OUTSIDE_LIMITED), SINCE),
            'SCHEDULED DELIVER'                       : new DeliverInside(new ScheduledTransfer('tr', INSIDE), QUOTED, SINCE),
            'SCHEDULED DELIVER with a limit'          : new DeliverInside(new ScheduledTransfer('tr', INSIDE_LIMITED), OF_THE_DAY, SINCE),
            'SCHEDULED RETURN inside'                 : new Return(new ScheduledTransfer('tr', INSIDE_LIMITED), null, SINCE),
            'SCHEDULED RETURN through a bank'         : new Return(new ScheduledTransfer('tr', OUTSIDE_LIMITED), null, SINCE),
            'PENDING DELIVER'                         : new Deliver(pending(OUTSIDE_LIMITED, OF_THE_DAY), SINCE),
            'PENDING DELIVER after an early return'   : new Deliver(returnedEarly(OUTSIDE_LIMITED, OF_THE_DAY), SINCE),
            'PENDING RETURN'                          : new Return(pending(OUTSIDE_LIMITED, OF_THE_DAY), 'AC04', SINCE),
            'SETTLED RETURN'                          : new Return(settled(OUTSIDE_LIMITED, OF_THE_DAY), 'AC04', SINCE),
    ]

    static final List<String> USD_OUT = ['acc -101 USD', 'exchange_USD 100 USD', 'fee_income_USD 1 USD']
    static final List<String> USD_BACK = ['acc 101 USD', 'exchange_USD -100 USD', 'fee_income_USD -1 USD']

    def "#name becomes #next, with #entries"() {
        given:
        def waiting = WAITING[name]

        when:
        def outcome = waiting.recorded(NOW)

        then:
        name.startsWith("${waiting.status()} ${waiting.request()}")
        outcome.transfer() == next
        entriesOf(outcome.ledgerTransactions()) == entries.collectEntries { kind, found -> [kind, found.sort(false)] }

        where:
        name                                         | next                                               | entries
        'PENDING PAY'                                | new CompletedTransfer('tr', INSIDE, QUOTED)        | [MOVE: USD_OUT + ['acc_b 92 EUR', 'exchange_EUR -92 EUR']]
        'PENDING SEND'                               | pending(OUTSIDE, QUOTED)                           | [HOLD: USD_OUT + ['bank_clearing_PARTNER_EUR 92 EUR', 'exchange_EUR -92 EUR']]
        'SCHEDULED SEND inside'                      | new ScheduledTransfer('tr', INSIDE)                | [HOLD: USD_OUT + ['exchange_EUR -92 EUR', 'in_transit_EUR 92 EUR']]
        'SCHEDULED SEND inside with a limit'         | new ScheduledTransfer('tr', INSIDE_LIMITED)        | [HOLD: USD_OUT]
        'SCHEDULED SEND through a bank'              | new ScheduledTransfer('tr', OUTSIDE)               | [HOLD: USD_OUT + ['bank_clearing_PARTNER_EUR 92 EUR', 'exchange_EUR -92 EUR']]
        'SCHEDULED SEND through a bank with a limit' | new ScheduledTransfer('tr', OUTSIDE_LIMITED)       | [HOLD: USD_OUT]
        'SCHEDULED DELIVER'                          | new CompletedTransfer('tr', INSIDE, QUOTED)        | [CANCEL: USD_BACK + ['exchange_EUR 92 EUR', 'in_transit_EUR -92 EUR'], MOVE: USD_OUT + ['acc_b 92 EUR', 'exchange_EUR -92 EUR']]
        'SCHEDULED DELIVER with a limit'             | new CompletedTransfer('tr', INSIDE_LIMITED, OF_THE_DAY) | [CANCEL: USD_BACK, MOVE: USD_OUT + ['acc_b 90 EUR', 'exchange_EUR -90 EUR']]
        'SCHEDULED RETURN inside'                    | new CancelledTransfer('tr', INSIDE_LIMITED)        | [CANCEL: USD_BACK]
        'SCHEDULED RETURN through a bank'            | new CancelledTransfer('tr', OUTSIDE_LIMITED)       | [CANCEL: USD_BACK]
        'PENDING DELIVER'                            | settled(OUTSIDE_LIMITED, OF_THE_DAY)               | [POST: USD_OUT + ['bank_clearing_PARTNER_EUR 90 EUR', 'exchange_EUR -90 EUR']]
        'PENDING DELIVER after an early return'      | new Return(settled(OUTSIDE_LIMITED, OF_THE_DAY), 'AC04', NOW) | [POST: USD_OUT + ['bank_clearing_PARTNER_EUR 90 EUR', 'exchange_EUR -90 EUR']]
        'PENDING RETURN'                             | new BankTransfer.Rejected('tr', OUTSIDE_LIMITED, OF_THE_DAY, 'AC04') | [CANCEL: USD_BACK + ['bank_clearing_PARTNER_EUR -90 EUR', 'exchange_EUR 90 EUR']]
        'SETTLED RETURN'                             | new BankTransfer.Returned('tr', OUTSIDE_LIMITED, OF_THE_DAY, 'AC04') | [REVERSE: ['acc 100 USD', 'exchange_USD -100 USD', 'bank_clearing_PARTNER_EUR -90 EUR', 'exchange_EUR 90 EUR']]
    }

    def "#requests, one after the other, leave #posted posted and #available available"() {
        when:
        def balance = requests.inject(Samples.balance(1000, 0)) { balance, WaitingTransfer waiting ->
            balance.afterAll(waiting.recorded(NOW).ledgerTransactions())
        }

        then:
        [balance.posted(), balance.available()] == [posted, available]

        where:
        requests                                                                                                                                                               | posted | available
        [new Send(pending(OUTSIDE, QUOTED), SINCE)]                                                                                                                            | 1000   | 899
        [new Send(pending(OUTSIDE, QUOTED), SINCE), new Deliver(pending(OUTSIDE, QUOTED), SINCE)]                                                                              | 899    | 899
        [new Send(pending(OUTSIDE, QUOTED), SINCE), new Return(pending(OUTSIDE, QUOTED), null, SINCE)]                                                                         | 1000   | 1000
        [new Send(pending(OUTSIDE, QUOTED), SINCE), new Deliver(pending(OUTSIDE, QUOTED), SINCE), new Return(settled(OUTSIDE, QUOTED), null, SINCE)]                           | 999    | 999
        [new Send(pending(OUTSIDE, QUOTED), SINCE), new Deliver(returnedEarly(OUTSIDE, QUOTED), SINCE), new Deliver(returnedEarly(OUTSIDE, QUOTED), SINCE).recorded(NOW).transfer()] | 999    | 999
        [new Send(new ScheduledTransfer('tr', INSIDE), SINCE), new DeliverInside(new ScheduledTransfer('tr', INSIDE), QUOTED, SINCE)]                                           | 899    | 899
        [new Send(new ScheduledTransfer('tr', INSIDE), SINCE), new Return(new ScheduledTransfer('tr', INSIDE), null, SINCE)]                                                   | 1000   | 1000
    }

    def "only a first request can be refused, and then #name is REJECTED and moves nothing"() {
        when:
        def outcome = WAITING[name].refused('AM04')

        then:
        outcome.transfer() == new BankTransfer.Rejected('tr', WAITING[name].quote(), QUOTED, 'AM04')
        outcome.ledgerTransactions() == []

        and:
        WAITING.findAll { it.value instanceof FirstRequest }.keySet() ==
                WAITING.keySet().findAll { it.contains(' PAY') || it.contains(' SEND') }
        WAITING.values().every { it.request().isFirst() == (it instanceof FirstRequest) }

        where:
        name << ['PENDING PAY', 'PENDING SEND', 'SCHEDULED SEND inside', 'SCHEDULED SEND through a bank']
    }

    def "the row of #name says returned: #returned, reason #reason and the price #price"() {
        given:
        def waiting = WAITING[name]

        when:
        def row = TransferRow.from(waiting)

        then:
        [row.status(), row.waitingFor()] == name.tokenize().take(2)
        row.waitingSince().toInstant() == SINCE
        [row.returnReceived(), row.reasonCode()] == [returned, reason]
        [row.usedExchangeRate(), row.paidAmount()] == [price.exchangeRate(), price.receivedAmount()]
        row.toTransfer(QuoteRow.from(waiting.quote()).toQuote()) == waiting

        where:
        name << WAITING.keySet()
        returned = name in ['PENDING DELIVER after an early return', 'SETTLED RETURN']
        reason = name in ['PENDING DELIVER after an early return', 'PENDING RETURN', 'SETTLED RETURN'] ? 'AC04' : null
        price = name in ['SCHEDULED DELIVER with a limit'] || name =~ /^PENDING (DELIVER|RETURN)|^SETTLED/ ? OF_THE_DAY : QUOTED
    }

    def "#name changes the balances of #accounts"() {
        expect:
        WAITING[name].accountBalances().collect { [it.accountId(), it.currency()] } == accounts

        where:
        name                                    | accounts
        'PENDING PAY'                           | [['acc', USD], ['acc_b', EUR]]
        'SCHEDULED SEND inside'                 | [['acc', USD]]
        'SCHEDULED DELIVER'                     | [['acc', USD], ['acc_b', EUR]]
        'SCHEDULED RETURN inside'               | [['acc', USD]]
        'PENDING DELIVER after an early return' | [['acc', USD]]
    }

    def "a return that arrives while DELIVER waits is kept, moves nothing, and follows"() {
        when:
        def after = WAITING['PENDING DELIVER'].sentThrough(Bank.PARTNER).apply(BankEventType.RETURNED, 'AC04', NOW)

        then:
        after == WAITING['PENDING DELIVER after an early return']
    }

    def "a bank that reports #event on #name gets #refusal"() {
        when:
        WAITING[name].sentThrough(Bank.PARTNER).apply(event, null, NOW)

        then:
        thrown(refusal)

        when:
        WAITING[name].sentThrough(Bank.NORTH)

        then:
        thrown(TransferNotFoundException)

        where:
        [name, event] << [WAITING.keySet(), BankEventType.values()].combinations() - [['PENDING DELIVER', BankEventType.RETURNED]]
        refusal = name == 'PENDING PAY' || name.startsWith('SCHEDULED') ? TransferNotFoundException
                : name == 'PENDING SEND' ? BankEventTooEarlyException : BankEventNotApplicableException
    }

    def "a refused event says that a return was received already"() {
        when:
        WAITING['PENDING DELIVER after an early return'].apply(BankEventType.RETURNED, 'AC04', NOW)

        then:
        def refused = thrown(BankEventNotApplicableException)
        refused.message == 'Transfer tr is PENDING with a return received and waits for DELIVER, so RETURNED can never apply'
    }

    private static Quote quote(Counterparty receiver, Bank bank, BigDecimal limit) {
        Samples.quote(Samples.order('acc', 100, receiver, EUR, LocalDate.of(2026, 1, 4), limit), QUOTED, bank)
    }

    private static BankTransfer.Pending pending(Quote quote, Price price) {
        new BankTransfer.Pending('tr', quote, price)
    }

    private static BankTransfer.ReturnedEarly returnedEarly(Quote quote, Price price) {
        new BankTransfer.ReturnedEarly('tr', quote, price, 'AC04')
    }

    private static BankTransfer.Settled settled(Quote quote, Price price) {
        new BankTransfer.Settled('tr', quote, price)
    }

    // Each kind of ledger transaction with its entries, sorted. A list keeps an entry that is there twice.
    private static Map<String, List<String>> entriesOf(List<LedgerTransaction> transactions) {
        transactions.groupBy { it.kind().name() }.collectEntries { kind, found ->
            [kind, found*.entries().flatten().collect { "${it.accountId()} ${it.amount().stripTrailingZeros().toPlainString()} ${it.currency()}".toString() }.sort()]
        }
    }
}
