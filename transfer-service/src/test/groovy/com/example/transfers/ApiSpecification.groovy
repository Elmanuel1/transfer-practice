package com.example.transfers

import com.example.ledger.LedgerAppRunner
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.services.transfer.TransferService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.function.Consumer

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ApiSpecification extends Specification {

    static final int REQUESTS = 20

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
    private static final HttpClient HTTP = HttpClient.newHttpClient()

    @DynamicPropertySource
    static void ledger(DynamicPropertyRegistry settings) {
        LedgerAppRunner.useIn(settings)
    }

    @LocalServerPort
    int port

    @Autowired
    JdbcClient jdbc

    @Autowired
    TransferService transferService

    @Autowired
    Database database

    def setup() {
        jdbc = testDataJdbc()
        setRates('USD.EUR': 0.92, 'EUR.USD': 1.05, 'USD.JPY': 150.25, 'USD.KWD': 0.307)
    }

    // The user of the app, unless it may not write test data.
    JdbcClient testDataJdbc() {
        jdbc
    }

    // Every API test, whatever it did, must leave books that add up, and a ledger that has what the transfers say.
    def cleanup() {
        LedgerAppRunner.booksAreRight()
        LedgerComparison.agree(testDataJdbc(), LedgerAppRunner.JDBC)
    }

    static class Reply {
        int status
        Object body
    }

    String newAccount(BigDecimal balance, String currency = 'USD', String bank = 'PARTNER') {
        def id = "acc_${UUID.randomUUID()}".toString()
        jdbc.sql("INSERT INTO accounts (id, bank, user_id) VALUES (?, ?, 'user_1')").params(id, bank).update()
        LedgerAppRunner.openAccount(id, [(currency): balance])
        id
    }

    // In place of the exchange-rates app. There is no Redis in these tests, so a new rate counts at once.
    void setRates(Map<String, BigDecimal> rates, Instant publishedAt = Instant.now()) {
        jdbc.sql('DELETE FROM exchange_rates').update()
        rates.each { pair, rate ->
            def (from, to) = pair.tokenize('.')
            jdbc.sql('INSERT INTO exchange_rates (from_currency, to_currency, rate, published_at, fetched_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)')
                    .params(from, to, rate, publishedAt.atOffset(ZoneOffset.UTC)).update()
        }
    }

    void addBalance(String accountId, BigDecimal balance, String currency) {
        LedgerAppRunner.addBalance(accountId, currency, balance)
    }

    static Map order(String accountId, BigDecimal amount) {
        [accountId: accountId, amount: amount, currency: 'USD', counterparty: SampleData.ADA_JSON]
    }

    Reply createQuote(Map order, String key = UUID.randomUUID()) {
        post('/quotes', order, ['Idempotency-Key': key])
    }

    // Through the bank of the account: the money is in transit.
    Reply sendOut(String accountId, BigDecimal amount) {
        createTransfer(createQuote(order(accountId, amount)).body.id)
    }

    String pendingTransfer(String accountId, BigDecimal amount) {
        sendOut(accountId, amount).body.id
    }

    Reply quote(String from, String to, Object amount, String currency = 'USD', String key = UUID.randomUUID()) {
        createQuote([accountId: from, amount: amount, currency: currency, counterparty: [accountId: to]], key)
    }

    Reply createTransfer(String quoteId) {
        post('/transfers', [quoteId: quoteId])
    }

    Reply moveMoney(String from, String to, BigDecimal amount) {
        createTransfer(quote(from, to, amount).body.id)
    }

    // The proxy of the bank answers, and transfer-consumer saves it and moves the money. They are other apps, so their work is done here.
    void bankReports(String transferId, String answer, String reasonCode = null) {
        saveBankReport(transferId, answer, reasonCode)
        carryOut(transferId)
    }

    void saveBankReport(String transferId, String answer, String reasonCode = null) {
        inTransaction { tx ->
            def transfer = transferService.findForUpdate(tx, transferId)
            transferService.update(tx, switch (answer) {
                case 'PAID' -> transfer.paid(Instant.now())
                case 'NOT_PAID' -> transfer.notPaid(reasonCode, Instant.now())
                case 'CANCELLED' -> transfer.cancelledByCustomer(Instant.now())
                case 'RETURNED' -> transfer.returned(reasonCode, Instant.now())
            })
        }
    }

    void inTransaction(Closure<?> work) {
        database.inTransaction(work as Consumer<DbTransaction>)
    }

    // An early return waits for two requests, one after the other.
    void carryOut(String transferId) {
        while (transferService.carryOut(transferId, Duration.ZERO, Duration.ofDays(1), Instant.now()).present) { }
    }

    /** What the transfer moved in the ledger, in order: from, to, the amount and its currency. */
    static List<List<Object>> movements(String transferId) {
        LedgerAppRunner.JDBC.sql('SELECT from_account_id, to_account_id, amount, currency FROM ledger_transactions WHERE client_id = ? ORDER BY id')
                .param(transferId).query().listOfRows()*.values()*.toList()
    }

    /** What the bank of the transfer got from us, in euros. */
    static BigDecimal sentToTheBank(String transferId) {
        LedgerAppRunner.JDBC.sql('''SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                               WHERE t.client_id = ? AND e.account_id = 'bank_clearing_PARTNER' AND e.currency = 'EUR\'''').param(transferId).query(BigDecimal).single()
    }

    // Posted and available. An account with several currencies needs the currency too.
    List<BigDecimal> balances(String accountId, String currency = null) {
        def found = get("/accounts/$accountId").body.balances.findAll { currency in [null, it.currency] }
        assert found.size() == 1
        [found[0].postedBalance, found[0].availableBalance]
    }

    Reply post(String path, Object body, Map<String, String> headers = [:]) {
        def json = body instanceof String ? body : JSON.writeValueAsString(body)
        def request = request(path).header('Content-Type', 'application/json')
                .POST(HttpRequest.BodyPublishers.ofString(json))
        headers.each { name, value -> request.header(name, value) }
        send(request)
    }

    Reply get(String path) {
        send(request(path))
    }

    // Fails when one of them fails, and returns only when all of them have ended.
    static <T> List<T> atTheSameMoment(int times = REQUESTS, Closure<T> work) {
        def start = new CountDownLatch(1)
        def pool = Executors.newFixedThreadPool(times)
        try {
            def running = (0..<times).collect { index ->
                pool.submit({ start.await(); work(index) } as Callable<T>)
            }
            start.countDown()
            running*.get()
        } finally {
            // When not all could start, those that did still wait here, and closing would wait for them forever.
            start.countDown()
            pool.close()
        }
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
    }

    private static Reply send(HttpRequest.Builder request) {
        def response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString())
        new Reply(status: response.statusCode(), body: response.body() ? JSON.readValue(response.body(), Object) : null)
    }
}
