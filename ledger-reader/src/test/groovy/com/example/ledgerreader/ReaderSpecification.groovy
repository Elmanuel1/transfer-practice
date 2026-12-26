package com.example.ledgerreader

import com.example.ledger.LedgerDatabase
import com.example.ledger.generated.*
import com.example.transfers.database.PostgresServer
import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.atomic.AtomicInteger

// Calls the running app over the network, as another app does.
@SpringBootTest
abstract class ReaderSpecification extends Specification {

    static final AtomicInteger NEXT = new AtomicInteger()
    static final OutsideAccount BOB_OUTSIDE =
            OutsideAccount.newBuilder().setName('Bob').setBank('Bobs bank').setAccountNumber('0123456789').build()

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        settings.add('spring.datasource.url') { LedgerDatabase.readerUrl() }
    }

    @LocalGrpcServerPort
    int port

    @Shared
    @AutoCleanup
    TestLedger ledger = new TestLedger()

    // The owner of the tables, and not the user of the app.
    JdbcClient jdbc = JdbcClient.create(PostgresServer.dataSource())
    ManagedChannel channel
    LedgerReaderGrpc.LedgerReaderBlockingStub reader
    String transfer = "tr_${NEXT.incrementAndGet()}"

    def setup() {
        channel = ManagedChannelBuilder.forAddress('127.0.0.1', port).usePlaintext().build()
        reader = LedgerReaderGrpc.newBlockingStub(channel)
    }

    def cleanup() {
        channel.shutdownNow()
    }

    String newAccount(Map<String, BigDecimal> money, String name = null) {
        def id = "acc_${NEXT.incrementAndGet()}".toString()
        jdbc.sql("INSERT INTO accounts (id, kind, name) VALUES (?, 'CUSTOMER', ?)").params([id, name]).update()
        money.each { currency, amount ->
            jdbc.sql('INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES (?, ?, ?, ?)')
                    .params(id, currency, amount, amount).update()
        }
        id
    }

    /** Currency, available and posted, or only the first two when nobody asks for the posted one. */
    List<List<String>> balances(String account, boolean withPosted = true) {
        reader.findBalances(FindBalancesRequest.newBuilder().setAccountId(account).setWithPostedAmount(withPosted).build())
                .balancesList.collect { it.hasPostedAmount() ? [it.currency, it.amount, it.postedAmount] : [it.currency, it.amount] }
    }

    List<Entry> entries(String account, long before = 0) {
        reader.findEntries(FindEntriesRequest.newBuilder().setAccountId(account).setBeforeId(before).build()).entriesList
    }

    static Send toBob(String sender, Object sent, Object fee = 0, String currency = 'USD') {
        Send.newBuilder().setSenderAccountId(sender).setSentAmount("$sent").setFee("$fee").setSenderCurrency('USD')
                .setReceiverOutside(BOB_OUTSIDE).setReceiverCurrency(currency).setPayingBank('PARTNER').build()
    }

    static Deliver delivery(Object received, String currency = 'USD') {
        Deliver.newBuilder().setReceivedAmount("$received").setReceiverCurrency(currency).setPaidByBank('PARTNER').build()
    }

    static Pay payment(String sender, String receiver, Object sent, Object fee = 0, Object received = sent, String currency = 'USD') {
        Pay.newBuilder().setSenderAccountId(sender).setSentAmount("$sent").setFee("$fee").setSenderCurrency('USD')
                .setReceiverAccountId(receiver).setReceivedAmount("$received").setReceiverCurrency(currency).build()
    }

    /** Payments that a bank has delivered, straight into the tables. Each has one entry of this account. */
    void addDelivered(String account, int payments) {
        def before = jdbc.sql('SELECT COALESCE(max(id), 0) FROM ledger_transactions').query(Long).single()
        jdbc.sql('''
                INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency)
                SELECT 'TRANSFER', :account || '_' || number, side.from_id, side.to_id, 1, 'USD', 'USD'
                FROM generate_series(1, :payments) AS number
                CROSS JOIN (VALUES (:account, 'in_transit'), ('in_transit', 'bank_clearing_PARTNER')) AS side (from_id, to_id)
                ORDER BY number''')
                .param('account', account).param('payments', payments).update()
        jdbc.sql('''
                INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
                SELECT id, from_account_id, 'bank_clearing_PARTNER', 'Sent', -amount, currency
                FROM ledger_transactions WHERE id > :before AND from_account_id = :account ORDER BY id''')
                .param('before', before).param('account', account).update()
        jdbc.sql('ANALYZE ledger_transactions, ledger_entries').update()
    }

    static Status.Code statusOf(Closure call) {
        try {
            call()
            Status.Code.OK
        } catch (StatusRuntimeException failed) {
            failed.status.code
        }
    }
}
