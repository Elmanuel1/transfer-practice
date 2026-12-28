package com.example.bank

import build.buf.validate.ValidateProto
import com.example.bank.generated.*
import com.example.transfers.apis.request.RequestValidator
import com.example.transfers.models.currency.Currency
import spock.lang.Specification

class BankRulesSpec extends Specification {

    def validator = new RequestValidator(BankProto.descriptor)

    def "a payment with #what keeps the rules"() {
        given:
        def payment = payment()
        change(payment)

        expect:
        validator.findProblem(payment.build()) == Optional.empty()

        where:
        what                    | change
        'the usual values'      | { }
        'the longest message'   | { it.message = 'm' * 140 }
        'a long BIC'            | { it.receiverBuilder.bank = 'ABCDUS33XXX' }
        'the longest postcode'  | { it.senderBuilder.postcode = '1' * 16 }
    }

    def "a wrong #field is refused"() {
        given:
        def payment = payment()
        change(payment)

        expect:
        validator.findProblem(payment.build()).orElseThrow().startsWith("$field ")

        where:
        field                     | change
        'amount'                  | { it.clearAmount() }
        'sender'                  | { it.clearSender() }
        'receiver'                | { it.clearReceiver() }
        'message'                 | { it.message = 'm' * 141 }
        'message'                 | { it.message = 'a\0' }
        'receiver.bank'           | { it.receiverBuilder.bank = 'ABCDUS3' }
        'sender.country'          | { it.senderBuilder.country = 'ng' }
    }

    def "#request.descriptorForType.name without its fields is refused"() {
        expect:
        validator.findProblem(request).present

        where:
        request << [SendRequest, CancelRequest, RequestCancellationRequest, ConfirmReturnRequest]*.defaultInstance
    }

    def "a call to find #count payments is #result"() {
        expect:
        validator.findProblem(FindRequest.newBuilder().addAllPaymentIds((0..<count)*.toString()).build()).empty == (result == 'allowed')

        where:
        count || result
        0     || 'allowed'
        100   || 'allowed'
        101   || 'refused'
    }

    def "the rules know every currency that we have, and no other"() {
        expect:
        Money.descriptor.findFieldByName('currency').options.getExtension(ValidateProto.field).string.inList == Currency.values()*.name()
    }

    private static SendRequest.Builder payment() {
        SendRequest.newBuilder().setPaymentId('tr_1').setAmount(Money.newBuilder().setValue('10.50').setCurrency('USD'))
                .setSender(Sender.newBuilder().setAccountId('acc_1').setName('Alice').setStreet('1 Main Street').setPostcode('10001').setTown('New York').setCountry('US'))
                .setReceiver(Receiver.newBuilder().setName('Bob').setBank('ABCDUS33').setAccountNumber('0123456789'))
    }
}
