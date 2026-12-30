package com.example.transfers.models.transfer

import com.example.transfers.exception.TransferFinishedException
import com.example.transfers.models.quote.QuoteRow
import com.example.transfers.models.transfer.WaitingTransfer.Return
import spock.lang.Specification

import java.time.Instant

import static com.example.transfers.models.transfer.Cancellation.REJECTED
import static com.example.transfers.models.transfer.Cancellation.REQUESTED

class CancelSpec extends Specification {

    static final Instant SINCE = WaitingTransferSpec.SINCE
    static final Instant NOW = WaitingTransferSpec.NOW
    static final WAITING = WaitingTransferSpec.WAITING
    static final OUTSIDE = WaitingTransferSpec.OUTSIDE
    static final INSIDE = WaitingTransferSpec.INSIDE
    static final PRICE = WaitingTransferSpec.QUOTED

    def "cancelling #name is #cancellation, and it still waits for the same since the same time"() {
        given:
        def waiting = WAITING[name]

        when:
        def after = waiting.cancel(NOW) as WaitingTransfer

        then:
        [after.cancellation(), after.request(), after.since(), after.status()] == [cancellation, waiting.request(), SINCE, waiting.status()]
        after.price() == waiting.price()

        and: "again changes nothing, and it is read as it was saved"
        after.cancel(NOW.plusSeconds(60)) == after
        TransferRow.from(after).toTransfer(QuoteRow.from(after.quote()).toQuote()) == after

        where:
        name << WAITING.keySet() - 'SETTLED RETURN'
        cancellation = name.contains(' SEND') || name.startsWith('SCHEDULED RETURN') ? REQUESTED : REJECTED
    }

    def "a scheduled transfer that waits for nothing gives its money back"() {
        given:
        def scheduled = new ScheduledTransfer('tr', INSIDE)

        expect:
        scheduled.cancel(NOW) == new Return(new ScheduledTransfer('tr', INSIDE, REQUESTED), null, NOW)
        scheduled.cancel(NOW).recorded(NOW) == new CancelledTransfer('tr', INSIDE, REQUESTED)
    }

    def "at a bank it is too late, and what follows keeps that"() {
        given:
        def cancelled = transfer.cancel(NOW)

        expect:
        cancelled == transfer.withCancellation(REJECTED)
        cancelled.cancel(NOW) == cancelled
        TransferRow.from(cancelled).toTransfer(QuoteRow.from(OUTSIDE).toQuote()) == cancelled

        where:
        transfer << [new BankTransfer.InProgress('tr', OUTSIDE, PRICE), new BankTransfer.ReturnedEarly('tr', OUTSIDE, PRICE, 'AC04', null)]
    }

    def "once the ledger took the money of #name, #time, a cancelled transfer gives it back"() {
        given:
        def sent = WAITING[name].cancel(NOW) as FirstRequest.Send

        when:
        def after = (time == 'in time' ? sent.recorded(NOW) : sent.recordedLate('AB03', NOW)) as Return

        then:
        [after.before(), after.reasonCode(), after.since()] == [sent.sent(), null, NOW]
        after.recorded(NOW) == new CancelledTransfer('tr', sent.quote(), REQUESTED)

        where:
        [name, time] << [WAITING.keySet().findAll { it.contains(' SEND') }, ['in time', 'late']].combinations()
    }

    def "when the ledger never took the money of #name, the cancellation is rejected too"() {
        expect:
        (WAITING[name].cancel(NOW) as FirstRequest).refused('AM04') ==
                new BankTransfer.Rejected('tr', WAITING[name].quote(), WAITING[name].price(), 'AM04', REJECTED)

        where:
        name << WAITING.findAll { it.value instanceof FirstRequest }.keySet()
    }

    def "#name that was cancelled too late ends as it would have, and says so"() {
        given:
        def end = WAITING[name].recorded(NOW)
        def cancelled = WAITING[name].cancel(NOW).recorded(NOW)

        expect:
        [cancelled.status(), cancelled.price(), cancelled.cancellation()] == [end.status(), end.price(), REJECTED]

        where:
        name << WAITING.keySet().findAll { it =~ /PAY|DELIVER|^IN_PROGRESS RETURN/ }
    }

    def "a transfer that is #transfer.status() cannot be cancelled"() {
        when:
        transfer.cancel(NOW)

        then:
        def refused = thrown(TransferFinishedException)
        refused.message == "Transfer tr is ${transfer.status()}, so it cannot be cancelled"

        where:
        transfer << [
                new CompletedTransfer('tr', INSIDE, PRICE),
                new CancelledTransfer('tr', INSIDE, null),
                new BankTransfer.Settled('tr', OUTSIDE, PRICE, REJECTED),
                WAITING['SETTLED RETURN'],
                new BankTransfer.Rejected('tr', OUTSIDE, PRICE, 'AC04', REJECTED),
                new BankTransfer.Returned('tr', OUTSIDE, PRICE, 'AC04', null)]
    }

    def "one that was cancelled because the customer asked stays that"() {
        given:
        def cancelled = new CancelledTransfer('tr', INSIDE, REQUESTED)

        expect:
        cancelled.cancel(NOW) == cancelled
    }
}
