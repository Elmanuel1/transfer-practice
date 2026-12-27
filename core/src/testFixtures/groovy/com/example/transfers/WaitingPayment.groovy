package com.example.transfers

import com.example.transfers.models.bank.Bank
import org.springframework.jdbc.core.simple.JdbcClient

/** A payment through a bank that is saved as a row, because no app makes one that waits for its bank yet. */
class WaitingPayment {

    /** Ada of acc_1 sends 10 USD to Bo, who gets 9.20 EUR. */
    static String save(JdbcClient jdbc, Map changes) {
        def id = UUID.randomUUID().toString()
        def row = [id: id, bank: Bank.PARTNER.name(), status: 'IN_PROGRESS', request: null, minutes: 0, wish: null] + changes
        jdbc.sql('''
                INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_name, receiver_account_number, receiver_bank, bank,
                    received_currency, payment_date, message, omitted_fields, fee, exchange_rate, received_amount, expires_at)
                VALUES (:id, :id, 'acc_1', 10, 'USD', 'Bo', 'DE89370400440532013000', 'DEUTDEFF', :bank, 'EUR', CURRENT_DATE, 'rent', '', 0.1, 0.92, 9.2, now());
                INSERT INTO transfers (id, quote_id, status, return_received, exchange_rate, received_amount, waiting_for, waiting_since, cancellation)
                VALUES (:id, :id, :status, FALSE, 0.92, 9.2, :request,
                        CASE WHEN :request::TEXT IS NOT NULL THEN now() - make_interval(mins => :minutes) END, :wish)''')
                .params(row).update()
        id
    }

    /** What the row says now: the status, what it waits for, the wish to cancel and the reason. */
    static List<String> state(JdbcClient jdbc, String id) {
        jdbc.sql('SELECT status, waiting_for, cancellation, reason_code FROM transfers WHERE id = ?').param(id).query().singleRow().values() as List
    }

    /** Changes with every update of the row, and so with every message that Debezium sends. */
    static String version(JdbcClient jdbc, String id) {
        jdbc.sql('SELECT xmin::TEXT FROM transfers WHERE id = ?').param(id).query(String).single()
    }
}
