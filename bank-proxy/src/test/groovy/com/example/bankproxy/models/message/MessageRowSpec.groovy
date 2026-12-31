package com.example.bankproxy.models.message

import com.example.bankproxy.exception.InvalidMessageException
import com.example.bankproxy.models.message.BankMessage.CancellationReport
import com.example.bankproxy.models.message.BankMessage.ReturnReport
import com.example.bankproxy.models.message.BankMessage.StatusReport
import com.example.bankproxy.models.payment.BankCancellationStatus.Code
import com.example.bankproxy.models.payment.BankReply
import com.example.bankproxy.models.payment.CancellationReply
import com.example.bankproxy.models.payment.OriginalTransactionReference
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.SendReply
import spock.lang.Specification

class MessageRowSpec extends Specification {

    def "a message that means #type is the same after it was saved"() {
        given:
        def message = message(content)

        when:
        def row = MessageRow.from(message)

        then:
        row.type() == type
        row.toMessage() == message

        where:
        content                                                          | type
        new StatusReport(new SendReply.Paid())                           | 'PAYMENT_PAID'
        new StatusReport(new SendReply.Failed('AC04'))                   | 'PAYMENT_FAILED'
        new StatusReport(new SendReply.InProgress())                     | 'PAYMENT_IN_PROGRESS'
        new StatusReport(new BankReply.UnknownCode('X'))                 | 'PAYMENT_STATUS_UNKNOWN'
        new CancellationReport(CancellationReply.of(Code.CNCL, null))    | 'CANCELLATION_ACCEPTED'
        new CancellationReport(CancellationReply.of(Code.RJCR, 'NOOR'))  | 'CANCELLATION_REJECTED'
        new CancellationReport(CancellationReply.of(Code.PDCR, null))    | 'CANCELLATION_PENDING'
        new CancellationReport(new BankReply.UnknownCode('X'))           | 'CANCELLATION_STATUS_UNKNOWN'
        new ReturnReport('AC04')                                         | 'MONEY_RETURNED'
    }

    def "every type can be read again"() {
        expect:
        MessageType.of(type.toContent('X', null)) == type

        where:
        type << MessageType.values()
    }

    def "a message that says nothing is not saved"() {
        when:
        MessageRow.from(message(content))

        then:
        thrown(InvalidMessageException)

        where:
        content << [new StatusReport(new BankReply.NoAnswer()), new CancellationReport(new BankReply.NoAnswer())]
    }

    private static BankMessage message(BankMessage.Content content) {
        new BankMessage('m1', new PaymentId('p1'), 'X', new OriginalTransactionReference('p1', 10.5G, 'USD', 'c1'), content)
    }
}
