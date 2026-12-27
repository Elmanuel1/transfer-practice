package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification
import com.example.transfers.SampleData

class PaymentDetailsApiSpec extends ApiSpecification {

    def "a transfer shows who receives it and the message, and its id is a version 4 UUID"() {
        when:
        def quoted = createQuote(order(newAccount(1000), 100) + [message: 'Invoice 123']).body
        def transfer = createTransfer(quoted.id).body

        then:
        get("/transfers/$transfer.id").body == transfer
        transfer.quote == quoted
        quoted.subMap('counterparty', 'message') == [counterparty: SampleData.ADA_JSON, message: 'Invoice 123']
        transfer.id ==~ /[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}/
        !transfer.containsKey('failure')
    }

    def "an account knows its holder"() {
        expect:
        get('/accounts/acc_4').body.holder ==
                [name: 'Dieter Braun', street: '3 Lindenweg', postcode: '10115', town: 'Berlin', country: 'DE']
    }

    def "after #events with reason #code the transfer is #status and explains #failure"() {
        given:
        def id = pendingTransfer(newAccount(1000), 100)

        when:
        events.each { assert bankEvent(id, it, UUID.randomUUID().toString(), code).status == 200 }

        then:
        get("/transfers/$id").body.with { [it.status, it.failure] } == [status, failure]

        where:
        events                  | code   | status     | failure
        ['REJECTED']            | 'AC01' | 'REJECTED' | [code: 'AC01', description: text('rejection', 'AC01')]
        ['SETTLED', 'RETURNED'] | 'AC04' | 'RETURNED' | [code: 'AC04', description: text('return', 'AC04')]
        ['RETURNED', 'SETTLED'] | 'AC04' | 'RETURNED' | [code: 'AC04', description: text('return', 'AC04')]
        ['REJECTED']            | 'ZZ99' | 'REJECTED' | [code: 'ZZ99']
        ['REJECTED']            | null   | 'REJECTED' | null
        ['SETTLED']             | 'AC01' | 'SETTLED'  | null
        ['RETURNED']            | 'AC04' | 'IN_PROGRESS'  | null
    }

    def "North Bank gives its reason with the payment"() {
        given:
        def id = pendingTransfer(newAccount(1000, 'USD', 'NORTH'), 100)

        expect:
        post('/bank-events/north', [notificationId: id, payment: [reference: id, status: 'DECLINED', reasonCode: 'AC01']]).status == 200

        when:
        carryOut(id)

        then:
        get("/transfers/$id").body.failure.code == 'AC01'
    }

    def "a reason that has not the form of a code is 400"() {
        expect:
        bankEvent(pendingTransfer(newAccount(1000), 100), 'REJECTED', 'e', 'wrong account').status == 400
    }

    private static String text(String list, String code) {
        def codes = new Properties()
        PaymentDetailsApiSpec.getResourceAsStream("/iso20022/$list-reasons.properties").withReader('UTF-8') { codes.load(it) }
        assert codes[code]
        codes[code]
    }
}
