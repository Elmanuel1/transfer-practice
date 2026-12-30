package com.example.transfers

import org.springframework.jdbc.core.simple.JdbcClient

// The transfers and the ledger have databases of their own, so no constraint sees both.
class LedgerComparison {

    // A transfer that waits is left out: nobody knows yet what the ledger did.
    private static final String TRANSFERS = '''
            SELECT t.id, t.status, t.received_amount, q.account_id, q.amount, q.fee, q.currency, q.received_currency, q.bank, q.receiver_account_id
            FROM transfers t JOIN quotes q ON q.id = t.quote_id WHERE t.waiting_for IS NULL'''
    // Our exchange account only stands between two currencies.
    private static final String MONEY = '''
            SELECT t.client_id, e.account_id, e.currency, SUM(e.amount) AS amount
            FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
            WHERE e.account_id <> 'exchange' GROUP BY t.client_id, e.account_id, e.currency HAVING SUM(e.amount) <> 0'''

    static void agree(JdbcClient transfers, JdbcClient ledger) {
        def recorded = ledger.sql(MONEY).query().listOfRows().groupBy { it.client_id }
        transfers.sql(TRANSFERS).query().listOfRows().each { transfer ->
            def found = (recorded[transfer.id] ?: []).collectEntries { [[it.account_id, it.currency], it.amount.stripTrailingZeros()] }
            assert found == expected(transfer): "$transfer.id is $transfer.status"
        }
    }

    // What each account has more or less because of the transfer.
    private static Map<List<String>, BigDecimal> expected(Map<String, Object> transfer) {
        def paid = transfer.amount + transfer.fee
        def sender = [transfer.account_id, transfer.currency]
        def fee = [(['fee_income', transfer.currency]): transfer.fee]
        def money = switch (transfer.status) {
            case ['REJECTED', 'CANCELLED'] -> [:]
            case ['PENDING', 'IN_PROGRESS', 'SCHEDULED'] -> fee + [(sender): -paid, (['in_transit', transfer.currency]): transfer.amount]
            case 'SETTLED' -> fee + [(sender): -paid, (["bank_clearing_$transfer.bank".toString(), transfer.received_currency]): transfer.received_amount]
            case 'RETURNED' -> fee + [(sender): -transfer.fee]
            case 'COMPLETED' -> fee + [(sender): -paid, ([transfer.receiver_account_id, transfer.received_currency]): transfer.received_amount]
        }
        money.findAll { it.value != 0 }.collectEntries { account, amount -> [account, amount.stripTrailingZeros()] }
    }
}
