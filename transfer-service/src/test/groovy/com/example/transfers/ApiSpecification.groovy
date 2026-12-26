package com.example.transfers

import com.example.transfers.services.transfer.TransferService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ApiSpecification extends Specification {

    static final int REQUESTS = 20

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
    private static final HttpClient HTTP = HttpClient.newHttpClient()

    @LocalServerPort
    int port

    @Autowired
    JdbcClient jdbc

    @Autowired
    TransferService transfers

    def setup() {
        jdbc = testDataJdbc()
        setRates('USD.EUR': 0.92, 'EUR.USD': 1.05, 'USD.JPY': 150.25, 'USD.KWD': 0.307)
    }

    // The user of the app, unless it may not write test data.
    JdbcClient testDataJdbc() {
        jdbc
    }

    // Every API test, whatever it did, must leave a ledger that adds up.
    def cleanup() {
        assert sumOfAllEntries() == 0
        assert unbalancedTransactions() == []
        assert balancesThatAreNotExplained() == []
    }

    BigDecimal sumOfAllEntries() {
        jdbc.sql('SELECT COALESCE(SUM(amount), 0) FROM ledger_entries').query(BigDecimal).single()
    }

    List<String> unbalancedTransactions() {
        jdbc.sql('''SELECT t.id FROM ledger_transactions t LEFT JOIN ledger_entries e ON e.ledger_transaction_id = t.id
                    GROUP BY t.id
                    HAVING COUNT(e.id) < 2 OR SUM(e.amount) <> 0 OR COUNT(DISTINCT e.currency) <> 1''')
                .query(String).list()
    }

    List<String> balancesThatAreNotExplained() {
        jdbc.sql('''SELECT b.account_id || ' ' || b.currency FROM balances b
                    LEFT JOIN ledger_entries e ON e.account_id = b.account_id AND e.currency = b.currency
                    LEFT JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                    LEFT JOIN ledger_transactions r ON r.resolves_id = t.id AND t.kind = 'HOLD'
                    GROUP BY b.account_id, b.currency, b.starting_balance, b.posted_balance, b.held_amount
                    HAVING b.posted_balance <> b.starting_balance
                               + SUM(CASE WHEN t.kind IN ('POST', 'REVERSE', 'MOVE') THEN e.amount ELSE 0 END)
                        OR b.held_amount <> -SUM(CASE WHEN t.kind = 'HOLD' AND r.id IS NULL THEN e.amount ELSE 0 END)''')
                .query(String).list()
    }

    static class Reply {
        int status
        Object body
    }

    String newAccount(BigDecimal balance, String currency = 'USD', String bank = 'PARTNER') {
        def id = "acc_${UUID.randomUUID()}".toString()
        jdbc.sql("INSERT INTO accounts (id, bank, user_id) VALUES (?, ?, 'user_1')").params(id, bank).update()
        addBalance(id, balance, currency)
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
        jdbc.sql('INSERT INTO balances (account_id, currency, starting_balance, posted_balance) VALUES (?, ?, ?, ?)')
                .params(accountId, currency, balance, balance).update()
    }

    static Map order(String accountId, BigDecimal amount) {
        [accountId: accountId, amount: amount, currency: 'USD', counterparty: Samples.ADA_JSON]
    }

    Reply createQuote(Map order, String key = UUID.randomUUID()) {
        post('/quotes', order, ['Idempotency-Key': key])
    }

    // Through the bank of the account: the money is held.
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

    // The bank reports, and transfer-consumer moves the money. It is another app, so its work is done here.
    Reply bankEvent(String transferId, String type, String eventId = UUID.randomUUID(), String reasonCode = null) {
        def reply = bankEventOnly(transferId, type, eventId, reasonCode)
        if (reply.status == 200) {
            carryOut(transferId)
        }
        reply
    }

    Reply bankEventOnly(String transferId, String type, String eventId = UUID.randomUUID(), String reasonCode = null) {
        post('/bank-events', [eventId: eventId, transferId: transferId, type: type, reasonCode: reasonCode])
    }

    // An early return waits for two requests, one after the other.
    void carryOut(String transferId) {
        while (transfers.carryOut(transferId, Duration.ZERO, Instant.now()).present) { }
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
