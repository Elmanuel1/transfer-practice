package com.example.ledger

import com.example.ledger.generated.*
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.health.v1.HealthGrpc
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import javax.sql.DataSource
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

// Calls the running app over the network, as another app does.
@SpringBootTest
abstract class LedgerSpecification extends Specification {

    static final AtomicInteger NEXT = new AtomicInteger()
    static final String BANK = 'PARTNER'

    // One server for all the tests of this module. It stops when the JVM ends, and a later run stops one that a killed JVM left.
    static final EmbeddedPostgres POSTGRES = EmbeddedPostgres.builder().setPGStartupWait(Duration.ofSeconds(60)).start()

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        settings.add('spring.datasource.url') { POSTGRES.getJdbcUrl('postgres', 'postgres') }
    }

    @LocalGrpcServerPort
    int port

    // Not the connection of the app, which only the writer uses.
    static final DataSource DATABASE = POSTGRES.postgresDatabase
    static final JdbcClient JDBC = JdbcClient.create(DATABASE)

    JdbcClient jdbc = JDBC
    DataSource dataSource = DATABASE
    ManagedChannel channel
    LedgerGrpc.LedgerBlockingStub ledger
    String transfer = "tr_${NEXT.incrementAndGet()}"

    def setup() {
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', port).usePlaintext().build()
        ledger = LedgerGrpc.newBlockingStub(channel)
        waitForTheWriter(channel)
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

    /** Such as record(hold: payment(alice, BANK, 40)) or record(post: Post.defaultInstance). */
    Answer record(Map<String, Object> asked) {
        send(request(asked))
    }

    Answer send(RecordRequest request) {
        ledger.record(request).answer
    }

    /** As a client does: it calls an instance only while that one says that it is the writer. */
    static void waitForTheWriter(ManagedChannel channel) {
        def health = HealthGrpc.newBlockingStub(channel)
        def service = HealthCheckRequest.newBuilder().setService(LedgerGrpc.SERVICE_NAME).build()
        new PollingConditions(timeout: 10, delay: 0.05).eventually {
            assert health.check(service).status == ServingStatus.SERVING
        }
    }

    RecordRequest request(Map<String, Object> asked) {
        def built = RecordRequest.newBuilder().setTransferId(transfer)
        asked.each { name, value -> built."$name" = value }
        built.build()
    }

    Answer post() {
        record(post: Post.defaultInstance)
    }

    Answer cancel() {
        record(cancel: Cancel.defaultInstance)
    }

    Answer reverse() {
        record(reverse: Reverse.defaultInstance)
    }

    /** In dollars, unless the receiver gets another currency. */
    static Payment payment(String sender, String receiver, Object sent, Object fee = 0, Object received = sent, String currency = 'USD') {
        def built = Payment.newBuilder().setSenderAccountId(sender).setSentAmount("$sent").setFee("$fee").setSenderCurrency('USD')
                .setReceivedAmount("$received").setReceiverCurrency(currency)
        (receiver == BANK ? built.setReceiverBank(BANK) : built.setReceiverAccountId(receiver)).build()
    }

    static HoldSent sent(String sender, Object amount, Object fee) {
        HoldSent.newBuilder().setSenderAccountId(sender).setSentAmount("$amount").setFee("$fee").setSenderCurrency('USD').build()
    }

    static HoldPayout payout(Object received, String currency = 'EUR') {
        HoldPayout.newBuilder().setReceiverBank(BANK).setReceivedAmount("$received").setReceiverCurrency(currency).build()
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

    /** What one ledger transaction, such as HOLD, stored for each account. */
    Map<String, BigDecimal> entries(String id) {
        jdbc.sql('SELECT account_id, amount FROM ledger_entries WHERE ledger_transaction_id = ?').param("$transfer:$id".toString())
                .query { row, number -> [row.getString(1), row.getBigDecimal(2)] }.list().collectEntries()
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

    static void waitingForARow(JdbcClient database = JDBC) {
        new PollingConditions(timeout: 5, delay: 0.01).eventually {
            assert database.sql("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock' AND wait_event <> 'advisory'")
                    .query(Integer).single() > 0
        }
    }

    static <T> List<T> atOnce(int calls, Closure<T> call) {
        def ready = new CountDownLatch(calls)
        def pool = Executors.newFixedThreadPool(calls)
        try {
            def work = (0..<calls).collect { index ->
                { ->
                    ready.countDown()
                    ready.await()
                    call.maximumNumberOfParameters ? call(index) : call()
                } as Callable<T>
            }
            return pool.invokeAll(work)*.get()
        } finally {
            pool.shutdownNow()
        }
    }
}
