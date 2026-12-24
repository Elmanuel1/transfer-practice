package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification

class PayoutApiSpec extends ApiSpecification {

    def "someone outside receives the quoted euros, and after #events the sender has #posted posted, #available available"() {
        given:
        def account = newAccount(10)
        def quoted = createQuote(order(account, 3.33) + [receivedCurrency: 'EUR']).body

        when:
        def pending = createTransfer(quoted.id).body
        events.each { assert bankEvent(pending.id, it).status == 200 }

        then:
        quoted.subMap('fee', 'exchangeRate', 'receivedAmount', 'receivedCurrency') ==
                [fee: 0.04, exchangeRate: 0.92, receivedAmount: 3.06, receivedCurrency: 'EUR']
        pending == [id: pending.id, status: 'PENDING', exchangeRate: 0.92, receivedAmount: 3.06, quote: quoted]
        balances(account) == [posted, available]
        sentToTheBank(pending.id) == euros

        where:
        events                  | posted | available | euros
        []                      | 10     | 6.63      | 0
        ['SETTLED']             | 6.63   | 6.63      | 3.06
        ['REJECTED']            | 10     | 10        | 0
        ['SETTLED', 'RETURNED'] | 9.96   | 9.96      | 0
        ['RETURNED', 'SETTLED'] | 9.96   | 9.96      | 0
    }

    def "the available balance must cover the amount and the fee when the quote is used"() {
        given:
        def account = newAccount(1009)

        expect:
        sendOut(account, 1000).status == 422
        sendOut(account, 999).status == 201
        balances(account) == [1009, 0.01]
    }

    def "an expired quote sends nothing to the bank"() {
        given:
        def account = newAccount(1000)
        def quoted = createQuote(order(account, 100)).body.id
        jdbc.sql('UPDATE quotes SET expires_at = CURRENT_TIMESTAMP WHERE id = ?').params(quoted).update()

        expect:
        createTransfer(quoted).status == 409
        balances(account) == [1000, 1000]
    }

    private BigDecimal sentToTheBank(String transfer) {
        jdbc.sql('''SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e
                    JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                    WHERE t.transfer_id = ? AND e.account_id = 'bank_clearing_PARTNER_EUR' AND t.kind IN ('POST', 'REVERSE')''')
                .params(transfer).query(BigDecimal).single()
    }
}
