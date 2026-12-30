package com.example.transfers.models.transfer

import com.example.transfers.exception.BankEventNotApplicableException
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.quote.QuoteRow
import spock.lang.Specification

import static com.example.transfers.models.transfer.Cancellation.REJECTED
import static com.example.transfers.models.transfer.Cancellation.REQUESTED
import static com.example.transfers.models.transfer.WaitingTransferSpec.NOW
import static com.example.transfers.models.transfer.WaitingTransferSpec.OF_THE_DAY
import static com.example.transfers.models.transfer.WaitingTransferSpec.OUTSIDE_LIMITED
import static com.example.transfers.models.transfer.WaitingTransferSpec.SINCE

class WaitingForBankSpec extends Specification {

    def "one that waits for #request with the cancellation #cancellation is read as it was saved"() {
        given:
        def waiting = waiting(request, cancellation)
        def row = TransferRow.from(waiting)

        expect:
        [row.status(), row.waitingFor(), row.waitingSince().toInstant(), row.reasonCode()] == ['IN_PROGRESS', request.name(), SINCE, null]
        row.toTransfer(QuoteRow.from(OUTSIDE_LIMITED).toQuote()) == waiting

        where:
        [request, cancellation] << [BankRequest.values(), [null, REQUESTED, REJECTED]].combinations()
    }

    def "cancelling one that waits for #request saves the wish, and it waits for the same since the same time"() {
        expect:
        waiting(request, null).cancel(NOW) == waiting(request, REQUESTED)
        waiting(request, REQUESTED).cancel(NOW) == waiting(request, REQUESTED)

        and: "the bank refused it before"
        waiting(request, REJECTED).cancel(NOW) == waiting(request, REJECTED)

        where:
        request << BankRequest.values()
    }

    def "the bank event #event does not apply, because only its proxy says what became of it"() {
        when:
        waiting(BankRequest.RESULT, null).apply(event, null, NOW)

        then:
        thrown(BankEventNotApplicableException)

        where:
        event << BankEventType.values()
    }

    def "once the proxy sent it, it waits for the result: from #request, with #wish, a refused cancellation: #refused"() {
        expect:
        waiting(request, wish).sent(refused, NOW) == new WaitingForBank(payment(after), BankRequest.RESULT, since)

        where:
        request                  | wish      | refused || after     | since
        BankRequest.SEND_TO_BANK | null      | false   || null      | NOW
        BankRequest.SEND_TO_BANK | REQUESTED | false   || REQUESTED | NOW
        BankRequest.SEND_TO_BANK | REQUESTED | true    || REJECTED  | NOW
        BankRequest.RESULT       | REQUESTED | false   || REQUESTED | SINCE
        BankRequest.RESULT       | REQUESTED | true    || REJECTED  | SINCE
        BankRequest.RESULT       | null      | true    || null      | SINCE
        BankRequest.RESULT       | REJECTED  | true    || REJECTED  | SINCE
    }

    def "a result with the wish #wish ends as #paid, #failed or #cancelled, once the ledger moved the money"() {
        given:
        def waiting = waiting(request, wish)

        expect:
        [waiting.paid(NOW), waiting.notPaid('AC04', NOW), waiting.cancelledByCustomer(NOW)]*.recorded(NOW)
                .collect { [it.status().name(), it.cancellation()] } == [paid, failed, cancelled]
        (waiting.notPaid('AC04', NOW).recorded(NOW) as BankTransfer.Rejected).reasonCode() == 'AC04'

        where:
        request                  | wish      || paid                  | failed                 | cancelled
        BankRequest.SEND_TO_BANK | null      || ['SETTLED', null]     | ['REJECTED', null]     | ['CANCELLED', REQUESTED]
        BankRequest.RESULT       | REQUESTED || ['SETTLED', REJECTED] | ['REJECTED', REJECTED] | ['CANCELLED', REQUESTED]
        BankRequest.RESULT       | REJECTED  || ['SETTLED', REJECTED] | ['REJECTED', REJECTED] | ['CANCELLED', REQUESTED]
    }

    private static BankTransfer.InProgress payment(Cancellation cancellation) {
        new BankTransfer.InProgress('tr', OUTSIDE_LIMITED, OF_THE_DAY, cancellation)
    }

    private static WaitingForBank waiting(BankRequest request, Cancellation cancellation) {
        new WaitingForBank(payment(cancellation), request, SINCE)
    }
}
