package com.example.ledger

import build.buf.validate.ValidateProto
import com.example.ledger.generated.*
import com.example.transfers.apis.request.RequestValidator
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import spock.lang.Specification

class LedgerRulesSpec extends Specification {

    static final String EURO_NOTE = '\uD83D\uDCB6'

    def validator = new RequestValidator(LedgerProto.descriptor)

    def "a payment to someone outside with #what keeps the rules"() {
        given:
        def payment = send()
        change(payment)

        expect:
        validator.findProblem(record(payment)) == Optional.empty()

        where:
        what                      | change
        'the usual values'        | { }
        'an id of 64'             | { it.senderAccountId = 'a' * 64 }
        'an id with a sign'       | { it.senderAccountId = 'acc_1:a-B' }
        'the longest amount'      | { it.sentAmount = '9' * 16 + '.999' }
        'the smallest amount'     | { it.sentAmount = '0.001' }
        'a customer to receive'   | { it.setReceiverAccountId('acc_2').clearPayingBank() }
        'the longest name'        | { it.receiverOutsideBuilder.name = EURO_NOTE * 140 }
        'spaces around a name'    | { it.receiverOutsideBuilder.name = ' Zoë\n' }
        'the longest account no.' | { it.receiverOutsideBuilder.accountNumber = '1' * 34 }
    }

    def "the value '#value' in #field is refused, and only the field is named"() {
        given:
        def payment = send()
        def target = field.startsWith('receiver_outside.') ? payment.receiverOutsideBuilder : payment
        target.setField(target.descriptorForType.findFieldByName(field - 'receiver_outside.'), value)

        when:
        def problem = validator.findProblem(record(payment)).orElseThrow()

        then:
        problem.startsWith("send.$field ")
        value.isBlank() || value == '0' || !problem.contains(value)

        where:
        field                             | value
        'sender_account_id'               | ''
        'sender_account_id'               | 'a' * 65
        'sender_account_id'               | 'Bob Smith'
        'sender_account_id'               | 'acc_1\n'
        'sent_amount'                     | ''
        'sent_amount'                     | '0'
        'sent_amount'                     | '0.000'
        'sent_amount'                     | '-1'
        'sent_amount'                     | '1E+999999999'
        'sent_amount'                     | '1' * 17
        'sent_amount'                     | '1.2345'
        'sent_amount'                     | '\u0661'
        'fee'                             | ''
        'fee'                             | '-1'
        'sender_currency'                 | 'usd'
        'receiver_currency'               | 'Bob Smith'
        'paying_bank'                     | 'Bob Smith'
        'receiver_outside.name'           | ' '
        'receiver_outside.name'           | EURO_NOTE * 141
        'receiver_outside.name'           | 'Bob\0'
        'receiver_outside.bank'           | ''
        'receiver_outside.bank'           | 'b' * 141
        'receiver_outside.account_number' | ''
        'receiver_outside.account_number' | 'GB29 NWBK'
        'receiver_outside.account_number' | '1' * 35
    }

    def "the value '#value' in #field of a payment inside is refused"() {
        given:
        def pay = Pay.newBuilder().setSenderAccountId('acc_1').setSentAmount('40').setFee('0').setSenderCurrency('USD')
                .setReceiverAccountId('acc_2').setReceivedAmount('40').setReceiverCurrency('USD')
        def request = RecordRequest.newBuilder().setProduct('TRANSFER').setClientId('tr_1')

        expect:
        validator.findProblem(request.setPay(pay).build()).empty
        validator.findProblem(request.setPay(pay.setField(Pay.descriptor.findFieldByName(field), value)).build()).orElseThrow().startsWith("pay.$field ")

        where:
        field                 | value
        'sender_account_id'   | 'Bob Smith'
        'sent_amount'         | '0'
        'sent_amount'         | '1E+9'
        'fee'                 | '-1'
        'receiver_account_id' | 'Bob Smith'
        'received_amount'     | '0'
        'received_amount'     | '1E+9'
    }

    def "a delivery needs an amount without an exponent"() {
        given:
        def deliver = Deliver.newBuilder().setReceivedAmount('40').setReceiverCurrency('USD')
        def request = RecordRequest.newBuilder().setProduct('TRANSFER').setClientId('tr_1')

        expect:
        validator.findProblem(request.setDeliver(deliver).build()).empty
        validator.findProblem(request.setDeliver(deliver.setReceivedAmount('1E+9')).build()).orElseThrow().startsWith('deliver.received_amount ')
    }

    def "a payment inside names its receiver by an id"() {
        expect:
        validator.findProblem(record(send().clearPayingBank().setReceiverAccountId('acc_2'))).empty
        validator.findProblem(record(send().clearPayingBank().setReceiverAccountId('Bob Smith'))).orElseThrow().startsWith('send.receiver_account_id ')
    }

    def "a text of only white space is refused, as in the public API"() {
        given:
        def whiteSpace = (1..0xFFFF).findAll { Character.isWhitespace(it) }.collect { Character.toString(it) }

        expect:
        whiteSpace.size() > 20
        whiteSpace.every { blank -> ['name', 'bank'].every { isRefused(it, blank) } }
        !isRefused('name', '\u3000Bob\u3000')
    }

    def "a request without #what is refused"() {
        expect:
        validator.findProblem(request).orElseThrow().contains(named)

        where:
        what                             | named         | request
        'anything to do'                 | 'request'     | record(send()).toBuilder().clearRequest().build()
        'a receiver'                     | 'send.receiver' | record(send().clearReceiver().clearPayingBank())
        'a bank for someone outside'     | 'paying_bank' | record(send().clearPayingBank())
        'someone outside for its bank'   | 'paying_bank' | record(send().setReceiverAccountId('acc_2'))
        'a product'                      | 'product'     | record(send()).toBuilder().clearProduct().build()
        'the request that it asks about' | 'request'     | RequestToConfirm.defaultInstance
    }

    def "a read of '#account' before #before is #result"() {
        when:
        def problem = validator.findProblem(FindEntriesRequest.newBuilder().setAccountId(account).setBeforeId(before).build())
        def ofBalances = validator.findProblem(FindBalancesRequest.newBuilder().setAccountId(account).build())

        then:
        problem.empty == (result == 'allowed')
        before < 0 || ofBalances.empty == problem.empty

        where:
        account                 | before || result
        'acc_1'                 | 0      || 'allowed'
        'acc_1'                 | 7      || 'allowed'
        'exchange_1'            | 0      || 'allowed'
        'acc_1'                 | -1     || 'refused'
        'Bob Smith'             | 0      || 'refused'
        'in_transit'            | 0      || 'refused'
        'fee_income'            | 0      || 'refused'
        'exchange'              | 0      || 'refused'
        'bank_clearing_PARTNER' | 0      || 'refused'
        'outside_1'             | 0      || 'refused'
    }

    def "the rules know every currency and bank that we have, and no other"() {
        given:
        def rules = [Pay, Send, Deliver].collectMany { it.descriptor.fields }.collectEntries { [it, it.options.getExtension(ValidateProto.field).string.inList] }

        expect:
        def currencies = rules.findAll { it.key.name.endsWith('_currency') }
        currencies.size() == 5
        currencies.values().every { it == Currency.values()*.name() }
        def banks = rules.findAll { it.key.name in ['paying_bank', 'paid_by_bank'] }
        banks.size() == 2
        banks.values().every { it == Bank.values()*.name() }
    }

    private boolean isRefused(String field, String value) {
        def payment = send()
        payment.receiverOutsideBuilder.setField(OutsideAccount.descriptor.findFieldByName(field), value)
        validator.findProblem(record(payment)).present
    }

    private static Send.Builder send() {
        Send.newBuilder().setSenderAccountId('acc_1').setSentAmount('40.00').setFee('0').setSenderCurrency('USD').setReceiverCurrency('EUR').setPayingBank('PARTNER')
                .setReceiverOutside(OutsideAccount.newBuilder().setName('Bob').setBank('ABCDUS33').setAccountNumber('GB29NWBK60161331926819'))
    }

    private static RecordRequest record(Send.Builder send) {
        RecordRequest.newBuilder().setProduct('TRANSFER').setClientId('tr_1').setSend(send).build()
    }
}
