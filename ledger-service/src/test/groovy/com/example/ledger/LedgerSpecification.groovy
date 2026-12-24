package com.example.ledger

import com.example.ledger.generated.Answer
import com.example.ledger.generated.Entry
import com.example.ledger.generated.Kind
import com.example.ledger.generated.LedgerGrpc
import com.example.ledger.generated.RecordRequest
import com.example.ledger.generated.Step
import com.example.ledger.generated.Transaction
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import spock.lang.Specification

import javax.sql.DataSource
import java.util.concurrent.atomic.AtomicInteger

// Calls the running app over the network, as another app does.
@SpringBootTest
abstract class LedgerSpecification extends Specification {

    static final AtomicInteger NEXT = new AtomicInteger()
    static final String BANK = 'bank_clearing_PARTNER_USD'

    @LocalGrpcServerPort
    int port

    @Autowired
    JdbcClient jdbc

    @Autowired
    DataSource dataSource

    ManagedChannel channel
    LedgerGrpc.LedgerBlockingStub ledger
    String transfer = "tr_${NEXT.incrementAndGet()}"

    def setup() {
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', port).usePlaintext().build()
        ledger = LedgerGrpc.newBlockingStub(channel)
    }

    def cleanup() {
        channel.shutdownNow()
    }

    String newAccount(Map<String, BigDecimal> money) {
        def id = "acc_${NEXT.incrementAndGet()}".toString()
        jdbc.sql("INSERT INTO accounts (id, kind) VALUES (?, 'CUSTOMER')").param(id).update()
        money.each { currency, amount ->
            jdbc.sql('INSERT INTO balances (account_id, currency, starting_balance, posted_balance) VALUES (?, ?, ?, ?)')
                    .params(id, currency, amount, amount).update()
        }
        id
    }

    Answer record(Transaction... transactions) {
        ledger.record(RecordRequest.newBuilder().setStep(step(transactions)).build()).answer
    }

    Step step(Transaction... transactions) {
        Step.newBuilder().setTransferId(transfer).addAllTransactions(transactions as List).build()
    }

    Transaction hold(Map<String, Object> amounts) {
        transaction('HOLD', null, amounts)
    }

    Transaction transaction(String kind, String resolves, Map<String, Object> amounts, String currency = 'USD') {
        def suffix = currency == 'USD' ? '' : ":$currency"
        def built = Transaction.newBuilder().setId("$transfer:$kind$suffix").setKind(Kind.valueOf("KIND_$kind")).setCurrency(currency)
        if (resolves) {
            built.setResolvesId("$transfer:$resolves$suffix")
        }
        amounts.each { account, amount ->
            built.addEntries(Entry.newBuilder().setAccountId(account).setAmount(amount.toString()))
        }
        built.build()
    }

    /** Posted and held. */
    List<BigDecimal> balance(String account, String currency = 'USD') {
        jdbc.sql('SELECT posted_balance, held_amount FROM balances WHERE account_id = ? AND currency = ?')
                .params(account, currency)
                .query { row, number -> [row.getBigDecimal(1), row.getBigDecimal(2)] }.single()
    }

    List<String> recorded() {
        jdbc.sql('SELECT id FROM ledger_transactions WHERE transfer_id = ? ORDER BY id').param(transfer).query(String).list()
                .collect { it - "$transfer:" }
    }

    /** Each currency adds up to zero, and each balance is what its entries say. */
    void booksAreRight() {
        assert jdbc.sql('SELECT ledger_transaction_id FROM ledger_entries GROUP BY ledger_transaction_id, currency HAVING SUM(amount) <> 0')
                .query(String).list() == []
        assert jdbc.sql('''
                SELECT b.account_id FROM balances b
                LEFT JOIN ledger_entries e ON e.account_id = b.account_id AND e.currency = b.currency
                LEFT JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                GROUP BY b.account_id, b.currency, b.starting_balance, b.posted_balance, b.held_amount
                HAVING b.posted_balance <> b.starting_balance
                           + COALESCE(SUM(CASE WHEN t.kind IN ('POST', 'REVERSE', 'MOVE') THEN e.amount END), 0)
                    OR b.held_amount <> COALESCE(SUM(CASE t.kind WHEN 'HOLD' THEN -e.amount
                                                                 WHEN 'POST' THEN e.amount
                                                                 WHEN 'CANCEL' THEN -e.amount END), 0)''')
                .query(String).list() == []
    }
}
