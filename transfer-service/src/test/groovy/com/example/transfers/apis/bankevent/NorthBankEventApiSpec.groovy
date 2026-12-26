package com.example.transfers.apis.bankevent

import com.example.transfers.ApiSpecification
import org.springframework.test.context.TestPropertySource

// Without a fee, so the amounts show only what the bank does.
@TestPropertySource(properties = 'transfers.fee-rate=0')
class NorthBankEventApiSpec extends ApiSpecification {

    def "#statuses from North Bank leave the transfer #status with #balances"() {
        given:
        def account = newAccount(1000, 'USD', 'NORTH')
        def transfer = pendingTransfer(account, 300)

        expect:
        statuses.every { north(transfer, it).status == 200 }
        get("/transfers/$transfer").body.status == status
        this.balances(account) == balances

        where:
        statuses                                | status     | balances
        ['RECEIVED', 'PROCESSING']              | 'IN_PROGRESS'  | [1000, 700]
        ['RECEIVED', 'PROCESSING', 'COMPLETED'] | 'SETTLED'  | [700, 700]
        ['DECLINED']                            | 'REJECTED' | [1000, 1000]
        ['CANCELLED']                           | 'REJECTED' | [1000, 1000]
        ['COMPLETED', 'SENT_BACK']              | 'RETURNED' | [1000, 1000]
        ['SENT_BACK', 'COMPLETED']              | 'RETURNED' | [1000, 1000]
    }

    def "a #status step is accepted without looking up its reference, and does not use up its id"() {
        given:
        def id = UUID.randomUUID().toString()
        def transfer = pendingTransfer(newAccount(1000, 'USD', 'NORTH'), 300)

        expect:
        north('tr_unknown', status, id).status == 200
        north(transfer, 'COMPLETED', id).status == 200

        where:
        status << ['RECEIVED', 'PROCESSING']
    }

    def "a repeated notification changes nothing"() {
        given:
        def account = newAccount(1000, 'USD', 'NORTH')
        def transfer = pendingTransfer(account, 300)

        expect:
        north(transfer, 'COMPLETED', 'n').status == 200
        north(transfer, 'COMPLETED', 'n').status == 200
        balances(account) == [700, 700]
    }

    def "two banks can use the same event id"() {
        given:
        def id = UUID.randomUUID().toString()
        def (partners, norths) = [newAccount(1000), newAccount(1000, 'USD', 'NORTH')]
        def (first, second) = [pendingTransfer(partners, 300), pendingTransfer(norths, 200)]

        expect:
        bankEvent(first, 'SETTLED', id).status == 200
        north(second, 'COMPLETED', id).status == 200
        [partners, norths].collect { balances(it) } == [[700, 700], [800, 800]]
    }

    def "a bank cannot report on a transfer that was sent through another bank"() {
        given:
        def id = UUID.randomUUID().toString()
        def (partners, norths) = [newAccount(1000), newAccount(1000, 'USD', 'NORTH')]
        def (partnerTransfer, northTransfer) = [pendingTransfer(partners, 300), pendingTransfer(norths, 300)]

        expect:
        north(partnerTransfer, 'COMPLETED', id).status == 404
        bankEvent(northTransfer, 'SETTLED').status == 404
        [partners, norths].collect { balances(it) } == [[1000, 700], [1000, 700]]

        and: "the refused event did not use up its id"
        north(northTransfer, 'COMPLETED', id).status == 200
    }

    def "a transfer keeps its bank when the account moves to another one"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)
        jdbc.sql("UPDATE accounts SET bank = 'NORTH' WHERE id = ?").params(account).update()

        expect:
        north(transfer, 'COMPLETED').status == 404
        bankEvent(transfer, 'SETTLED').status == 200
        north(pendingTransfer(account, 300), 'COMPLETED').status == 200
    }

    def "an unknown transfer is 404, and a body in another format is 400: #body"() {
        expect:
        north('tr_unknown', 'COMPLETED').status == 404
        post('/bank-events/north', body).status == 400

        where:
        body << [
                '{}',
                '{"eventId":"e","transferId":"t","type":"SETTLED"}',
                '{"notificationId":"n","payment":{"reference":"t"}}',
                '{"notificationId":"n","payment":{"reference":"t","status":"SETTLED"}}',
        ]
    }

    private Reply north(String reference, String status, String id = UUID.randomUUID()) {
        def reply = post('/bank-events/north', [notificationId: id, payment: [reference: reference, status: status]])
        if (reply.status == 200 && reference != 'tr_unknown') {
            carryOut(reference)
        }
        reply
    }
}
