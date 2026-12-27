package com.example.transfers.models.transfer

import com.example.transfers.Samples
import com.example.transfers.exception.BankEventNotApplicableException
import com.example.transfers.exception.BankEventTooEarlyException
import com.example.transfers.exception.TransferNotFoundException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.bankevent.BankEventType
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
            'PENDING SEND'                            : new Send(inProgress(OUTSIDE, QUOTED), SINCE),
            'SCHEDULED SEND inside'                   : new Send(new ScheduledTransfer('tr', INSIDE), SINCE),
            'SCHEDULED SEND inside with a limit'      : new Send(new ScheduledTransfer('tr', INSIDE_LIMITED), SINCE),
            'SCHEDULED SEND through a bank'           : new Send(new ScheduledTransfer('tr', OUTSIDE), SINCE),
            'SCHEDULED SEND through a bank with a limit': new Send(new ScheduledTransfer('tr', OUTSIDE_LIMITED), SINCE),
            'SCHEDULED DELIVER'                       : new DeliverInside(new ScheduledTransfer('tr', INSIDE), QUOTED, SINCE),
            'SCHEDULED DELIVER with a limit'          : new DeliverInside(new ScheduledTransfer('tr', INSIDE_LIMITED), OF_THE_DAY, SINCE),
            'SCHEDULED RETURN inside'                 : new Return(new ScheduledTransfer('tr', INSIDE_LIMITED), null, SINCE),
            'SCHEDULED RETURN through a bank'         : new Return(new ScheduledTransfer('tr', OUTSIDE_LIMITED), null, SINCE),
            'IN_PROGRESS DELIVER'                         : new Deliver(inProgress(OUTSIDE_LIMITED, OF_THE_DAY), SINCE),
            'IN_PROGRESS DELIVER after an early return'   : new Deliver(returnedEarly(OUTSIDE_LIMITED, OF_THE_DAY), SINCE),
            'IN_PROGRESS RETURN'                          : new Return(inProgress(OUTSIDE_LIMITED, OF_THE_DAY), 'AC04', SINCE),
            'SETTLED RETURN'                          : new Return(settled(OUTSIDE_LIMITED, OF_THE_DAY), 'AC04', SINCE),
    ]

    def "#name becomes #next"() {
        given:
        def waiting = WAITING[name]

        expect:
        name.startsWith("${waiting.status()} ${waiting.request()}")
        waiting.recorded(NOW) == next

        where:
        name                                         | next
        'PENDING PAY'                                | new CompletedTransfer('tr', INSIDE, QUOTED)
        'PENDING SEND'                               | inProgress(OUTSIDE, QUOTED)
        'SCHEDULED SEND inside'                      | new ScheduledTransfer('tr', INSIDE)
        'SCHEDULED SEND inside with a limit'         | new ScheduledTransfer('tr', INSIDE_LIMITED)
        'SCHEDULED SEND through a bank'              | new ScheduledTransfer('tr', OUTSIDE)
        'SCHEDULED SEND through a bank with a limit' | new ScheduledTransfer('tr', OUTSIDE_LIMITED)
        'SCHEDULED DELIVER'                          | new CompletedTransfer('tr', INSIDE, QUOTED)
        'SCHEDULED DELIVER with a limit'             | new CompletedTransfer('tr', INSIDE_LIMITED, OF_THE_DAY)
        'SCHEDULED RETURN inside'                    | new CancelledTransfer('tr', INSIDE_LIMITED, null)
        'SCHEDULED RETURN through a bank'            | new CancelledTransfer('tr', OUTSIDE_LIMITED, null)
        'IN_PROGRESS DELIVER'                            | settled(OUTSIDE_LIMITED, OF_THE_DAY)
        'IN_PROGRESS DELIVER after an early return'      | new Return(settled(OUTSIDE_LIMITED, OF_THE_DAY), 'AC04', NOW)
        'IN_PROGRESS RETURN'                             | new BankTransfer.Rejected('tr', OUTSIDE_LIMITED, OF_THE_DAY, 'AC04', null)
        'SETTLED RETURN'                             | new BankTransfer.Returned('tr', OUTSIDE_LIMITED, OF_THE_DAY, 'AC04', null)
    }

    def "#name that the ledger did too late becomes #next"() {
        expect:
        WAITING[name].recordedLate('AB03', NOW) == (next == 'a return' ? new Return(inProgress(OUTSIDE, QUOTED), 'AB03', NOW) : WAITING[name].recorded(NOW))

        where: "only a payment that a bank has to send today is given back"
        name << WAITING.keySet()
        next = name == 'PENDING SEND' ? 'a return' : 'the same as in time'
    }

    def "only a first request can be refused, and then #name is REJECTED"() {
        expect:
        WAITING[name].refused('AM04') == new BankTransfer.Rejected('tr', WAITING[name].quote(), QUOTED, 'AM04', null)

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
        returned = name in ['IN_PROGRESS DELIVER after an early return', 'SETTLED RETURN']
        reason = name in ['IN_PROGRESS DELIVER after an early return', 'IN_PROGRESS RETURN', 'SETTLED RETURN'] ? 'AC04' : null
        price = name in ['SCHEDULED DELIVER with a limit'] || name =~ /^IN_PROGRESS (DELIVER|RETURN)|^SETTLED/ ? OF_THE_DAY : QUOTED
    }

    def "a PENDING row of the version before IN_PROGRESS that waits for #request is read as in progress"() {
        given:
        def row = TransferRow.from(next)
        def old = new TransferRow(row.transferId(), row.quoteId(), 'PENDING', row.returnReceived(), row.reasonCode(),
                row.usedExchangeRate(), row.paidAmount(), row.waitingFor(), row.waitingSince(), null)

        expect:
        old.toTransfer(QuoteRow.from(next.quote()).toQuote()) == next

        where:
        request   | next
        'nothing' | inProgress(OUTSIDE, QUOTED)
        'nothing, after an early return' | returnedEarly(OUTSIDE, QUOTED)
        'DELIVER' | WAITING['IN_PROGRESS DELIVER']
        'RETURN'  | WAITING['IN_PROGRESS RETURN']
    }

    def "a return that arrives while DELIVER waits is kept, and follows"() {
        when:
        def after = WAITING['IN_PROGRESS DELIVER'].sentThrough(Bank.PARTNER).apply(BankEventType.RETURNED, 'AC04', NOW)

        then:
        after == WAITING['IN_PROGRESS DELIVER after an early return']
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
        [name, event] << [WAITING.keySet(), BankEventType.values()].combinations() - [['IN_PROGRESS DELIVER', BankEventType.RETURNED]]
        refusal = name == 'PENDING PAY' || name.startsWith('SCHEDULED') ? TransferNotFoundException
                : name == 'PENDING SEND' ? BankEventTooEarlyException : BankEventNotApplicableException
    }

    def "a refused event says that a return was received already"() {
        when:
        WAITING['IN_PROGRESS DELIVER after an early return'].apply(BankEventType.RETURNED, 'AC04', NOW)

        then:
        def refused = thrown(BankEventNotApplicableException)
        refused.message == 'Transfer tr is IN_PROGRESS with a return received and waits for DELIVER, so RETURNED can never apply'
    }

    private static Quote quote(Counterparty receiver, Bank bank, BigDecimal limit) {
        Samples.quote(Samples.order('acc', 100, receiver, EUR, LocalDate.of(2026, 1, 4), limit), QUOTED, bank)
    }

    private static BankTransfer.InProgress inProgress(Quote quote, Price price) {
        new BankTransfer.InProgress('tr', quote, price)
    }

    private static BankTransfer.ReturnedEarly returnedEarly(Quote quote, Price price) {
        new BankTransfer.ReturnedEarly('tr', quote, price, 'AC04', null)
    }

    private static BankTransfer.Settled settled(Quote quote, Price price) {
        new BankTransfer.Settled('tr', quote, price, null)
    }
}
