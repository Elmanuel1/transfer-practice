package com.example.transfers.apis.bankevent

import com.example.transfers.ApiSpecification
import org.springframework.test.context.TestPropertySource

// Without a fee, so the amounts show only what the bank does.
@TestPropertySource(properties = 'transfers.fee-rate=0')
class BankEventApiSpec extends ApiSpecification {

    def "a settled transfer lowers the posted balance too, and stays in the statement as it was"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)

        expect:
        bankEvent(transfer, 'SETTLED').status == 200
        get("/transfers/$transfer").body.status == 'SETTLED'
        balances(account) == [700, 700]
        get("/accounts/$account/ledger").body == [[transferId: transfer, description: 'Sent', amount: -300, currency: 'USD']]
    }

    def "a rejected transfer gives the money back, and the statement has both"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)

        expect:
        bankEvent(transfer, 'REJECTED').status == 200
        get("/transfers/$transfer").body.status == 'REJECTED'
        balances(account) == [1000, 1000]
        get("/accounts/$account/ledger").body == [
                [transferId: transfer, description: 'Returned', amount: 300, currency: 'USD'],
                [transferId: transfer, description: 'Sent', amount: -300, currency: 'USD']]
    }

    def "a return that arrives before its settlement waits for it"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)

        expect: 'the return is accepted and changes nothing yet'
        bankEvent(transfer, 'RETURNED').status == 200
        get("/transfers/$transfer").body.status == 'IN_PROGRESS'
        balances(account) == [1000, 700]

        and: 'a rejection can no longer apply'
        bankEvent(transfer, 'REJECTED').with { [it.status, it.body.detail] } == [409, "Transfer $transfer is IN_PROGRESS with a return received, so REJECTED can never apply".toString()]

        and: 'the settlement completes both'
        bankEvent(transfer, 'SETTLED').status == 200
        get("/transfers/$transfer").body.status == 'RETURNED'
        balances(account) == [1000, 1000]
        get("/accounts/$account/ledger").body == [
                [transferId: transfer, description: 'Returned', amount: 300, currency: 'USD'],
                [transferId: transfer, description: 'Sent', amount: -300, currency: 'USD']]
    }

    def "a repeated event is accepted and changes nothing"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)
        def eventId = UUID.randomUUID().toString()

        expect:
        bankEvent(transfer, 'SETTLED', eventId).status == 200
        bankEvent(transfer, 'SETTLED', eventId).status == 200
        bankEvent(transfer, 'RETURNED').status == 200
        bankEvent(transfer, 'SETTLED', eventId).status == 200
        get("/transfers/$transfer").body.status == 'RETURNED'
        balances(account) == [1000, 1000]
        get("/accounts/$account/ledger").body*.amount == [300, -300]
    }

    def "an event id that was used for another #what is 409 and changes nothing"() {
        given:
        def account = newAccount(1000)
        def first = pendingTransfer(account, 300)
        def second = pendingTransfer(account, 200)
        def eventId = UUID.randomUUID().toString()
        bankEvent(first, 'SETTLED', eventId)

        when:
        def reply = bankEvent(what == 'transfer' ? second : first, type, eventId)

        then:
        [reply.status, reply.body.detail] == [409, "PARTNER already used event id $eventId for something else".toString()]
        [first, second].collect { get("/transfers/$it").body.status } == ['SETTLED', 'IN_PROGRESS']
        balances(account) == [700, 500]

        where:
        what       | type
        'transfer' | 'SETTLED'
        'step'     | 'RETURNED'
    }

    def "an event that can never apply is 409, changes nothing, and stays 409 when repeated"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)
        bankEvent(transfer, 'SETTLED')

        expect:
        bankEvent(transfer, 'REJECTED', "late-$transfer").status == 409
        bankEvent(transfer, 'REJECTED', "late-$transfer").status == 409
        get("/transfers/$transfer").body.status == 'SETTLED'
        balances(account) == [700, 700]
    }

    def "the ledger lists several transfers newest first and explains the available balance"() {
        given:
        def account = newAccount(1000)
        def first = pendingTransfer(account, 100)
        def second = pendingTransfer(account, 200)
        bankEvent(second, 'SETTLED')
        bankEvent(first, 'SETTLED')
        bankEvent(second, 'RETURNED')

        when:
        def ledger = get("/accounts/$account/ledger").body

        then:
        ledger.collect { [it.transferId, it.description, it.amount] } ==
                [[second, 'Returned', 200], [second, 'Sent', -200], [first, 'Sent', -100]]
        1000 + ledger*.amount.sum() == balances(account)[1]
    }

    def "an unknown transfer or account is 404"() {
        expect:
        bankEvent('tr_unknown', 'SETTLED').status == 404
        get('/accounts/acc_unknown/ledger').status == 404
    }

    def "an invalid event is 400: #body"() {
        expect:
        post('/bank-events', body).status == 400

        where:
        body << [
                '{}',
                '{"transferId":"tr","type":"SETTLED"}',
                '{"eventId":"e","type":"SETTLED"}',
                '{"eventId":"e\\nERROR fake","transferId":"tr","type":"SETTLED"}',
                '{"eventId":"e","transferId":"tr"}',
                '{"eventId":"e","transferId":"tr","type":"LOST"}',
                '{"eventId":"e","transferId":"tr","type":2}',
        ]
    }

    def "a refused event names the field that is wrong"() {
        expect:
        post('/bank-events', '{"eventId":"","transferId":"tr","type":"SETTLED"}').body.detail == 'eventId must not be blank'
    }
}
