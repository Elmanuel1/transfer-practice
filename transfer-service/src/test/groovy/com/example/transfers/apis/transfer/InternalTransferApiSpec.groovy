package com.example.transfers.apis.transfer

import com.example.transfers.SampleData
import java.time.LocalDate
import java.time.ZoneOffset
import com.example.transfers.ApiSpecification
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import org.springframework.beans.factory.annotation.Autowired
import spock.util.concurrent.PollingConditions

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

class InternalTransferApiSpec extends ApiSpecification {

    @Autowired
    Database database

    @Autowired
    QuoteService quoteService

    @Autowired
    TransferRepository transferRepository

    def "a quote gives the price, with a fee of 1% rounded up, and moves no money"() {
        given:
        def from = newAccount(20)
        def to = newAccount(0.50)

        when:
        def reply = quote(from, to, 10.01)

        then:
        reply.status == 201
        reply.body == [id: reply.body.id, accountId: from, amount: 10.01, currency: 'USD', counterparty: [accountId: to],
                       paymentDate: LocalDate.now(ZoneOffset.UTC).toString(), fee: 0.11, exchangeRate: 1,
                       receivedAmount: 10.01, receivedCurrency: 'USD', expiresAt: reply.body.expiresAt]
        Instant.parse(reply.body.expiresAt) > Instant.now()
        get("/quotes/${reply.body.id}").body == reply.body
        get("/transfers/${reply.body.id}").status == 404
        balances(from) == [20, 20]
    }

    def "a transfer inside moves the money at once, and the sender also pays the fee"() {
        given:
        def from = newAccount(20)
        def to = newAccount(0.50)
        def quoted = quote(from, to, 10.01).body

        when:
        def reply = createTransfer(quoted.id)

        then:
        reply.status == 201
        reply.body == [id: reply.body.id, status: 'COMPLETED', exchangeRate: 1, receivedAmount: 10.01, quote: quoted]
        get("/transfers/${reply.body.id}").body == reply.body
        balances(from) == [9.88, 9.88]
        balances(to) == [10.51, 10.51]
        get("/accounts/$from/ledger").body == [
                [transferId: reply.body.id, description: 'Fee', amount: -0.11, currency: 'USD'],
                [transferId: reply.body.id, description: 'Sent', amount: -10.01, currency: 'USD']]
        get("/accounts/$to/ledger").body == [[transferId: reply.body.id, description: 'Received', amount: 10.01, currency: 'USD']]
        movements(reply.body.id) == [[from, to, 10.01, 'USD'], [from, 'fee_income', 0.11, 'USD']]
    }

    def "a transfer between currencies uses the quoted rate, also when the rate has changed since"() {
        given:
        def from = newAccount(10)
        def to = newAccount(0, 'EUR')
        def quoted = quote(from, to, 3.33).body

        when:
        setRates('USD.EUR': 0.50)
        def transfer = createTransfer(quoted.id).body

        then:
        quoted.subMap('fee', 'exchangeRate', 'receivedAmount', 'receivedCurrency') ==
                [fee: 0.04, exchangeRate: 0.92, receivedAmount: 3.06, receivedCurrency: 'EUR']
        balances(from) == [6.63, 6.63]
        balances(to) == [3.06, 3.06]
        [transfer.exchangeRate, transfer.receivedAmount] == [0.92, 3.06]
        movements(transfer.id) == [[from, 'exchange', 3.33, 'USD'], ['exchange', to, 3.06, 'EUR'], [from, 'fee_income', 0.04, 'USD']]
        quote(from, to, 100).body.exchangeRate == 0.5
    }

    def "an expired quote is refused, but one that was used still returns its transfer"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0)
        def (expired, used) = [quote(from, to, 100).body.id, quote(from, to, 100).body.id]
        def transfer = createTransfer(used).body
        jdbc.sql("UPDATE quotes SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 minute' WHERE account_id = ?").params(from).update()

        expect:
        createTransfer(expired).status == 409
        createTransfer(used).with { [it.status, it.body.id, it.body.status] } == [201, transfer.id, 'COMPLETED']
        balances(from) == [899, 899]
    }

    def "a request that came in time and waited until the quote had expired is refused, like the one after it"() {
        given: "another request that saves its transfer first, and fails after the quote has expired"
        def from = newAccount(1000)
        def quoted = quote(from, newAccount(0), 100).body.id
        jdbc.sql('UPDATE quotes SET expires_at = ? WHERE id = ?').params(Instant.now().plusMillis(500).atOffset(ZoneOffset.UTC), quoted).update()
        def quote = quoteService.find(quoted)
        CompletableFuture<Reply> waiting = null

        when:
        database.inTransaction({ tx ->
            transferRepository.insert(tx, Transfer.start(UUID.randomUUID().toString(), quote, Instant.now()))
            waiting = CompletableFuture.supplyAsync { createTransfer(quoted) }
            new PollingConditions(timeout: 5).eventually {
                assert jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()")
                        .query(Integer).single() == 1
                assert !Instant.now().isBefore(quote.expiresAt())
            }
            throw new IllegalStateException('the first request fails')
        } as Consumer<DbTransaction>)

        then:
        thrown(IllegalStateException)
        [waiting.get().status, createTransfer(quoted).status] == [409, 409]
        balances(from) == [1000, 1000]
    }

    def "the available balance must cover the amount and the fee when the quote is used, to the cent"() {
        given:
        def from = newAccount(1009)
        def to = newAccount(0)
        pendingTransfer(from, 100)
        def tooMuch = quote(from, to, 900).body.id

        expect:
        createTransfer(tooMuch).status == 422
        moveMoney(from, to, 899).status == 201
        balances(from) == [101.01, 0.01]
    }

    def "a payment that was refused for too little money stays refused, and a new quote works once the money is there"() {
        given:
        def (from, to, other) = [newAccount(100), newAccount(0), newAccount(1000)]
        def quoted = quote(from, to, 200).body.id

        expect:
        createTransfer(quoted).status == 422
        moveMoney(other, from, 200).status == 201
        createTransfer(quoted).with { [it.status, it.body.status, it.body.failure.code] } == [201, 'REJECTED', 'AM04']
        [balances(from), balances(to)] == [[300, 300], [0, 0]]
        moveMoney(from, to, 200).status == 201
        [balances(from), balances(to)] == [[98, 98], [200, 200]]
    }

    def "with a rate of 11 minutes ago a conversion is 503, and a transfer in one currency still works"() {
        given:
        setRates('USD.EUR': 0.92, Instant.now().minus(11, ChronoUnit.MINUTES))

        expect:
        quote('acc_1', 'acc_4', 100).status == 503
        quote('acc_1', 'acc_2', 100).status == 201
    }

    def "the counterparty decides the route: #receiver is #status"() {
        given:
        def from = newAccount(1000)

        expect:
        createTransfer(createQuote(order(from, 100) + [counterparty: receiver == 'our account' ? [accountId: newAccount(0)] : SampleData.ADA_JSON + [name: receiver]]).body.id).body.status == status

        where:
        receiver          | status
        'our account'     | 'COMPLETED'
        'Ada'             | 'IN_PROGRESS'
        'acc_1'           | 'IN_PROGRESS'
        'fee_income_USD'  | 'IN_PROGRESS'
    }

    def "refused with #status: #currency from #from to #to"() {
        expect:
        quote(from, to, 0.01, currency).status == status

        where:
        from             | to             | currency | status
        'acc_1'          | 'acc_1'        | 'USD'    | 422
        'acc_1'          | 'acc_2'        | 'CAD'    | 422
        'acc_1'          | 'acc_4'        | 'USD'    | 422
        'acc_3'          | 'acc_4'        | 'CAD'    | 422
        'acc_unknown'    | 'acc_1'        | 'USD'    | 404
        'acc_1'          | 'acc_unknown'  | 'USD'    | 404
        'fee_income_USD' | 'acc_1'        | 'USD'    | 404
    }

    def "the same key returns the first quote, also without rates, and with another body it is refused"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0, 'EUR')
        def key = UUID.randomUUID().toString()
        def first = quote(from, to, 100, 'USD', key)

        when:
        setRates([:])

        then:
        first.status == 201
        quote(from, to, 100, 'USD', key).body == first.body
        quote(from, to, 101, 'USD', key).status == 422
        createQuote(order(from, 100), key).status == 422
    }

    def "a repeat that leaves out the currency of the receiver is refused, because it asks for another one"() {
        given:
        def to = newAccount(0)
        addBalance(to, 0, 'EUR')
        def body = order(newAccount(1000), 100) + [counterparty: [accountId: to]]
        def key = UUID.randomUUID().toString()

        expect:
        createQuote(body + [receivedCurrency: 'EUR'], key).body.receivedCurrency == 'EUR'
        createQuote(body, key).status == 422
        createQuote(body).body.receivedCurrency == 'USD'
    }

    def "a received currency of #asked for a EUR account is #status"() {
        expect:
        createQuote(order(newAccount(1000), 100) + [counterparty: [accountId: 'acc_4'], receivedCurrency: asked]).status == status

        where:
        asked | status
        null  | 201
        'EUR' | 201
        'USD' | 422
    }

    def "an unknown transfer is 404"() {
        expect:
        get('/transfers/tr_unknown').status == 404
    }
}
