package com.example.transfers

import org.springframework.dao.DuplicateKeyException

class LedgerSpec extends ApiSpecification {

    def "the sum of all entries is zero after every step of #events"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)

        expect:
        sumOfAllEntries() == 0
        events.each {
            assert bankEvent(transfer, it).status == 200
            assert sumOfAllEntries() == 0
            assert unbalancedTransactions() == []
            assert balancesThatAreNotExplained() == []
        }
        kinds(transfer) == expected

        where:
        events                  | expected
        ['SETTLED']             | ['HOLD', 'POST']
        ['REJECTED']            | ['HOLD', 'CANCEL']
        ['SETTLED', 'RETURNED'] | ['HOLD', 'POST', 'REVERSE']
        ['RETURNED', 'SETTLED'] | ['HOLD', 'POST', 'REVERSE']
    }

    def "a refused transfer and a refused event write nothing to the ledger"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)
        bankEvent(transfer, 'REJECTED')
        def before = entryCount()

        expect:
        sendOut(account, 1001).status == 422
        bankEvent(transfer, 'SETTLED').status == 409
        entryCount() == before
    }

    def "the database refuses to resolve one hold twice"() {
        given:
        def transfer = pendingTransfer(newAccount(1000), 300)
        bankEvent(transfer, 'SETTLED')

        when:
        jdbc.sql("INSERT INTO ledger_transactions (id, transfer_id, kind, resolves_id) VALUES (?, ?, 'CANCEL', ?)")
                .params("$transfer:CANCEL".toString(), transfer, "$transfer:HOLD".toString()).update()

        then:
        thrown(DuplicateKeyException)
    }

    def "the bank clearing account cannot be read or used through the API"() {
        expect:
        get('/accounts/bank_clearing_PARTNER_USD').status == 404
        get('/accounts/bank_clearing_PARTNER_USD/ledger').status == 404
        createQuote(order('bank_clearing_PARTNER_USD', 1)).status == 404
    }

    private List<String> kinds(String transfer) {
        jdbc.sql('SELECT kind FROM ledger_transactions WHERE transfer_id = ?')
                .params(transfer).query(String).list().sort { ['HOLD', 'POST', 'CANCEL', 'REVERSE'].indexOf(it) }
    }

    private long entryCount() {
        jdbc.sql('SELECT COUNT(*) FROM ledger_entries').query(Long).single()
    }
}
