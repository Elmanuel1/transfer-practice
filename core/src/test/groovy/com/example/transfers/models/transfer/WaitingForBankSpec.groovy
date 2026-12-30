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

    private static WaitingForBank waiting(BankRequest request, Cancellation cancellation) {
        new WaitingForBank(new BankTransfer.InProgress('tr', OUTSIDE_LIMITED, OF_THE_DAY, cancellation), request, SINCE)
    }
}
