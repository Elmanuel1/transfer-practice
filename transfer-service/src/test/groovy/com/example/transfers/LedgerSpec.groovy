package com.example.transfers

import com.example.ledger.LedgerAppRunner

class LedgerSpec extends ApiSpecification {

    def "after #events the statement has #descriptions, and explains the available balance"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)

        when:
        events.each { assert bankEvent(transfer, it).status == 200 }

        then:
        def statement = get("/accounts/$account/ledger").body
        statement*.description == descriptions
        statement*.transferId.unique() == [transfer]
        1000 + statement*.amount.sum() == balances(account)[1]

        where:
        events                  | descriptions
        []                      | ['Fee', 'Sent']
        ['SETTLED']             | ['Fee', 'Sent']
        ['REJECTED']            | ['Fee returned', 'Returned', 'Fee', 'Sent']
        ['SETTLED', 'RETURNED'] | ['Returned', 'Fee', 'Sent']
        ['RETURNED', 'SETTLED'] | ['Returned', 'Fee', 'Sent']
    }

    def "a refused transfer and a refused event write nothing to the ledger"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)
        bankEvent(transfer, 'REJECTED')
        def before = get("/accounts/$account/ledger").body

        expect:
        sendOut(account, 1001).status == 422
        bankEvent(transfer, 'SETTLED').status == 409
        get("/accounts/$account/ledger").body == before
    }

    def "a statement of 501 entries has all of them, newest first"() {
        given: "one more than the ledger gives at once"
        def (from, to) = [newAccount(501), newAccount(0)]
        LedgerAppRunner.JDBC.sql('''
                WITH moved AS (
                    INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency)
                    SELECT 'TRANSFER', :from || '_' || number, :from, :to, 1, 'USD', 'USD' FROM generate_series(1, 501) AS number ORDER BY number
                    RETURNING id
                ), changed AS (
                    UPDATE balances SET balance = 501 - balance WHERE account_id IN (:from, :to)
                )
                INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
                SELECT id, :from, :to, 'Sent', -1, 'USD' FROM moved UNION ALL SELECT id, :to, :from, 'Received', 1, 'USD' FROM moved''')
                .param('from', from).param('to', to).update()

        when:
        def ids = get("/accounts/$from/ledger").body*.transferId

        then:
        ids.size() == 501
        ids == (501..1).collect { "${from}_$it".toString() }
    }

    def "an account of our own cannot be read or used through the API"() {
        expect:
        get('/accounts/bank_clearing_PARTNER').status == 404
        get('/accounts/bank_clearing_PARTNER/ledger').status == 404
        createQuote(order('bank_clearing_PARTNER', 1)).status == 404
    }
}
