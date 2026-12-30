package com.example.fictionalbankproxy

import com.example.bank.generated.CancellationStatus
import com.example.bank.generated.Money
import com.example.bank.generated.RequestCancellationRequest
import spock.lang.AutoCleanup
import spock.lang.Shared

import static com.example.fictionalbank.FictionalBank.cutsTheConnection
import static com.example.fictionalbank.FictionalBank.says
import static com.example.fictionalbank.FictionalBank.takes

// A bank that takes no cancellation requests.
class NoCancellationSpec extends FictionalBankSpecification {

    @Shared
    @AutoCleanup
    ProxyApp app = new ProxyApp(bank.url(), ['bank-proxy.takes-cancellation-requests': false])

    def "a customer hears at once that a sent payment cannot be cancelled"() {
        given:
        bank.onSend(id, takes('PDNG'))
        app.calls.send(payment(id))
        settled(1, 0)

        when:
        def answer = app.calls.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id)
                .setAmount(Money.newBuilder().setValue('10.50').setCurrency('USD')).build()).payment

        then:
        answer.cancellation == CancellationStatus.CANCELLATION_STATUS_REJECTED
        settled(1, 1)
        bank.cancellations(id).empty
        row().status == 'IN_PROGRESS'
    }

    def "a person is told each time when the bank does not have a payment after the last send, and the status requests go on"() {
        given:
        bank.onSend(id, *([cutsTheConnection(false)] * 3))
        app.calls.send(payment(id))
        settled(1, 0)

        when:
        [2, 3].each {
            timePasses(NOT_FOUND_COUNTS_AFTER)
            settled(it, it - 1)
        }

        then:
        errors().empty

        when: "the first status request that counts gets no answer"
        bank.onStatus(id, says(500, 'error'))
        timePasses(NOT_FOUND_COUNTS_AFTER)
        settled(3, 3)
        2.times {
            timePasses('5 minutes')
            settled(3, 4 + it)
        }

        then:
        errors() == ["Payment $id is not at the bank after the last send, and cannot be cancelled there".toString()] * 2
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 3]
        bank.cancellations(id).empty
    }
}
