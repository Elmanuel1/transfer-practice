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
    static final OutsideAccount BOB_OUTSIDE =
            OutsideAccount.newBuilder().setName('Bob').setBank('Bobs bank').setAccountNumber('0123456789').build()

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
            jdbc.sql('INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES (?, ?, ?, ?)')
                    .params(id, currency, amount, amount).update()
        }
        id
    }

    /** Such as record(send: money(alice, BOB_OUTSIDE, 40)) or record(return: Return.defaultInstance). */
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
        def built = RecordRequest.newBuilder().setProduct('TRANSFER').setClientId(transfer)
        asked.each { name, value -> built."$name" = value }
        built.build()
    }

    /** Through a bank, unless the receiver is a customer. */
    Answer deliver(Object received = 40, String currency = 'USD', String bank = 'PARTNER') {
        record(deliver: delivery(received, currency, bank))
    }

    Answer giveBack() {
        record(return: Return.defaultInstance)
    }

    Answer giveBackAfterDeliver() {
        record(return: Return.newBuilder().setAfterDeliver(true).build())
    }

    /** In dollars, unless the receiver gets another currency. */
    static Pay payment(String sender, String receiver, Object sent, Object fee = 0, Object received = sent, String currency = 'USD') {
        Pay.newBuilder().setSenderAccountId(sender).setSentAmount("$sent").setFee("$fee").setSenderCurrency('USD')
                .setReceiverAccountId(receiver).setReceivedAmount("$received").setReceiverCurrency(currency).build()
    }

    static Send money(String sender, Object receiver, Object sent, Object fee = 0, String currency = 'USD', String bank = 'PARTNER') {
        def built = Send.newBuilder().setSenderAccountId(sender).setSentAmount("$sent").setFee("$fee").setSenderCurrency('USD')
                .setReceiverCurrency(currency)
        (receiver instanceof OutsideAccount ? built.setReceiverOutside(receiver).setPayingBank(bank) : built.setReceiverAccountId("$receiver")).build()
    }

    static Deliver delivery(Object received, String currency = 'USD', String bank = 'PARTNER') {
        Deliver.newBuilder().setReceivedAmount("$received").setReceiverCurrency(currency).setPaidByBank(bank).build()
    }

    BigDecimal balance(String account, String currency = 'USD') {
        jdbc.sql('SELECT balance FROM balances WHERE account_id = ? AND currency = ?').params(account, currency).query(BigDecimal).single()
    }

    /** From, to, amount and currency of each transaction of this payment, in the order in which they were saved. */
    List<List> recorded(String clientId = transfer) {
        jdbc.sql('SELECT from_account_id, to_account_id, amount, currency FROM ledger_transactions WHERE client_id = ? ORDER BY id')
                .param(clientId)
                .query { row, number -> [row.getString(1), row.getString(2), row.getBigDecimal(3).stripTrailingZeros(), row.getString(4)] }
                .list()
    }

    /** What the statement of a customer says: description, name of the other one, amount and currency. */
    List<List> statement(String account) {
        jdbc.sql('''
                SELECT e.description, other.name, e.amount, e.currency
                FROM ledger_entries e JOIN accounts other ON other.id = e.other_account_id
                WHERE e.account_id = ? ORDER BY e.id''')
                .param(account)
                .query { row, number -> [row.getString(1), row.getString(2), row.getBigDecimal(3).stripTrailingZeros(), row.getString(4)] }
                .list()
    }

    int refusals(String clientId = transfer) {
        jdbc.sql('SELECT count(*) FROM refused_payments WHERE client_id = ?').param(clientId).query(Integer).single()
    }

    /** Each transaction has two sides that add up to zero, each balance is what its entries say, and no payment uses money of another. */
    void booksAreRight() {
        assert jdbc.sql('''
                SELECT t.id FROM ledger_transactions t
                LEFT JOIN ledger_entries e ON e.ledger_transaction_id = t.id
                GROUP BY t.id
                HAVING count(e.id) <> 2
                    OR count(e.id) FILTER (WHERE e.currency = t.currency AND (e.account_id, e.amount)
                                           IN ((t.from_account_id, -t.amount), (t.to_account_id, t.amount))) <> 2''')
                .query(Long).list() == []
        assert jdbc.sql('''
                SELECT b.account_id FROM balances b
                LEFT JOIN ledger_entries e ON e.account_id = b.account_id AND e.currency = b.currency
                GROUP BY b.account_id, b.currency
                HAVING b.balance <> b.starting_balance + COALESCE(SUM(e.amount), 0)''')
                .query(String).list() == []
        assert jdbc.sql('''
                SELECT t.client_id FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                WHERE e.account_id = 'in_transit' OR e.account_id LIKE 'bank_clearing%'
                GROUP BY t.product, t.client_id, e.account_id, e.currency HAVING SUM(e.amount) < 0''')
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
