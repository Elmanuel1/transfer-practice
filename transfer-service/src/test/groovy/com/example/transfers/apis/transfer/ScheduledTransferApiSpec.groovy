package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification
import com.example.transfers.Samples
import com.example.transfers.exception.MissingExchangeRateException
import com.example.transfers.services.transfer.TransferService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

import java.time.LocalDate
import java.time.ZoneOffset

class ScheduledTransferApiSpec extends ApiSpecification {

    static final File RATES = File.createTempFile('rates', '.properties')

    @DynamicPropertySource
    static void rates(DynamicPropertyRegistry registry) {
        registry.add('exchange-rates.file') { RATES.toString() }
    }

    @Autowired
    TransferService transfers

    LocalDate today = LocalDate.now(ZoneOffset.UTC)

    def setup() {
        RATES.text = 'USD.EUR=0.92'
    }

    def cleanupSpec() {
        RATES.delete()
    }

    def "to someone outside, the money is held until the payment date, and then goes to the bank once"() {
        given:
        def account = newAccount(1000)
        def id = scheduled(account, Samples.ADA_JSON)

        expect: "the bank does not have it yet"
        get("/transfers/$id").body.with { [it.status, it.quote.paymentDate] } == ['SCHEDULED', today.plusDays(3).toString()]
        balances(account) == [1000, 899]
        bankEvent(id, 'SETTLED').status == 404

        when: "the day before"
        sendDue(2)

        then:
        get("/transfers/$id").body.status == 'SCHEDULED'

        when:
        2.times { sendDue(3) }

        then:
        get("/transfers/$id").body.status == 'PENDING'
        balances(account) == [1000, 899]
        bankEvent(id, 'SETTLED').status == 200
        balances(account) == [899, 899]
    }

    def "to our own #currency account, the money arrives on the payment date, once"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0, currency)
        def id = scheduled(from, [accountId: to])

        expect:
        [balances(from), balances(to)] == [[1000, 899], [0, 0]]
        get("/accounts/$from/ledger").body == []

        when:
        2.times { sendDue(3) }

        then:
        get("/transfers/$id").body.status == 'COMPLETED'
        [balances(from), balances(to)] == [[899, 899], [received, received]]
        get("/accounts/$from/ledger").body*.amount == [-101]

        where:
        currency | received
        'USD'    | 100
        'EUR'    | 92
    }

    def "two runs at the same moment send a transfer once"() {
        given:
        def (from, to) = [newAccount(1000), newAccount(0)]
        def id = scheduled(from, [accountId: to])

        when:
        atTheSameMoment(4) { sendDue(3) }

        then:
        get("/transfers/$id").body.status == 'COMPLETED'
        [balances(from), balances(to)] == [[899, 899], [100, 100]]
    }

    def "the held money must be there from the start, and later transfers cannot use it"() {
        given:
        def account = newAccount(150)

        expect:
        scheduled(account, Samples.ADA_JSON)
        sendOut(account, 100).status == 422
    }

    def "a payment date of today plus #days days is #status"() {
        expect:
        createQuote(order(newAccount(1000), 100) + [paymentDate: today.plusDays(days).toString()]).status == status

        where:
        days | status
        -1   | 422
        0    | 201
        30   | 201
        32   | 422
    }

    def "to our own account with a limit of 5%, a rate of #rate on the day: #status, the receiver gets #received"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0, 'EUR')
        def id = scheduled(from, [accountId: to], [maxRateChangePercent: 5])

        expect:
        [balances(from), balances(to)] == [[1000, 899], [0, 0]]

        when:
        RATES.text = "USD.EUR=$rate"
        2.times { sendDue(3) }

        then:
        def transfer = get("/transfers/$id").body
        [transfer.status, transfer.quote.maxRateChangePercent, transfer.failure?.code] == [status, 5, failure]
        [transfer.exchangeRate, transfer.quote.exchangeRate] == [used, 0.92]
        [balances(from), balances(to)] == [[left, left], [received, received]]
        createTransfer(transfer.quote.id).body == transfer

        where:
        rate | status      | used | received | left | failure
        0.89 | 'COMPLETED' | 0.89 | 89       | 899  | null
        1.10 | 'COMPLETED' | 1.10 | 110      | 899  | null
        0.80 | 'CANCELLED' | 0.92 | 0        | 1000 | 'RATE_CHANGED'
    }

    def "to someone outside with a limit, the bank gets the new price, and #event leaves #balance"() {
        given:
        def account = newAccount(1000)
        def id = scheduled(account, Samples.ADA_JSON, [receivedCurrency: 'EUR', maxRateChangePercent: 5])

        when:
        RATES.text = 'USD.EUR=0.90'
        sendDue(3)

        then:
        get("/transfers/$id").body.with { [it.status, it.receivedAmount, it.quote.receivedAmount, it.quote.fee] } == ['PENDING', 90, 92, 1]
        balances(account) == [1000, 899]

        when:
        bankEvent(id, event)

        then:
        balances(account) == [balance, balance]
        clearing(id) == cleared

        where:
        event      | balance | cleared
        'SETTLED'  | 899     | 90
        'REJECTED' | 1000    | 0
    }

    def "to someone outside, a rate that fell too far cancels it, and the bank cannot report on it"() {
        given:
        def account = newAccount(1000)
        def id = scheduled(account, Samples.ADA_JSON, [receivedCurrency: 'EUR', maxRateChangePercent: 5])

        when:
        RATES.text = 'USD.EUR=0.50'
        sendDue(3)

        then:
        get("/transfers/$id").body.status == 'CANCELLED'
        balances(account) == [1000, 1000]
        bankEvent(id, 'SETTLED').status == 404
    }

    def "without a limit, the price of the quote stays, also when there is no rate on the day"() {
        given:
        def to = newAccount(0, 'EUR')
        def id = scheduled(newAccount(1000), [accountId: to])

        when:
        RATES.text = ''
        sendDue(3)

        then:
        get("/transfers/$id").body.status == 'COMPLETED'
        balances(to) == [92, 92]
    }

    def "with a limit and no rate on the day, it waits with the money held, and is sent when the rate is back"() {
        given:
        def from = newAccount(1000)
        def id = scheduled(from, [accountId: newAccount(0, 'EUR')], [maxRateChangePercent: 5])

        when:
        RATES.text = ''
        sendDue(3)

        then:
        thrown(MissingExchangeRateException)
        get("/transfers/$id").body.status == 'SCHEDULED'
        balances(from) == [1000, 899]

        when:
        RATES.text = 'USD.EUR=0.92'
        sendDue(3)

        then:
        get("/transfers/$id").body.status == 'COMPLETED'
    }

    def "sent today with a limit of 5%, a rate of #rate: #status, the receiver gets #received"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0, 'EUR')
        def quote = createQuote(order(from, 100) + [counterparty: [accountId: to], maxRateChangePercent: 5]).body

        when:
        RATES.text = "USD.EUR=$rate"
        def reply = createTransfer(quote.id)

        then:
        reply.status == 201
        [reply.body.status, reply.body.failure?.code, reply.body.exchangeRate] == [status, failure, used]
        [balances(from), balances(to)] == [[left, left], [received, received]]

        when: 'it is sent again, without any rates'
        RATES.text = ''

        then:
        createTransfer(quote.id).body == reply.body

        where:
        rate | status      | used | received | left | failure
        0.90 | 'COMPLETED' | 0.90 | 90       | 899  | null
        1.10 | 'COMPLETED' | 1.10 | 110      | 899  | null
        0.80 | 'CANCELLED' | 0.92 | 0        | 1000 | 'RATE_CHANGED'
    }

    def "sent today to someone outside with a limit, the bank gets the new price"() {
        given:
        def account = newAccount(1000)
        def quote = createQuote(order(account, 100) + [receivedCurrency: 'EUR', maxRateChangePercent: 5]).body

        when:
        RATES.text = 'USD.EUR=0.90'
        def id = createTransfer(quote.id).body.id
        bankEvent(id, 'SETTLED')

        then:
        balances(account) == [899, 899]
        clearing(id) == 90
    }

    def "sent today with a limit and no rate, nothing moves, and the quote can be used again"() {
        given:
        def from = newAccount(1000)
        def quote = createQuote(order(from, 100) + [receivedCurrency: 'EUR', maxRateChangePercent: 5]).body

        when:
        RATES.text = ''

        then:
        createTransfer(quote.id).status == 422
        balances(from) == [1000, 1000]

        when:
        RATES.text = 'USD.EUR=0.92'

        then:
        createTransfer(quote.id).body.status == 'PENDING'
    }

    def "a quote for tomorrow that is used just after midnight still has its limit"() {
        given:
        def from = newAccount(1000)
        def tomorrow = today.plusDays(1)
        def quote = createQuote(order(from, 100) + [receivedCurrency: 'EUR', maxRateChangePercent: 5, paymentDate: tomorrow.toString()]).body
        def midnight = tomorrow.atStartOfDay().toInstant(ZoneOffset.UTC)
        jdbc.sql('UPDATE quotes SET expires_at = ? WHERE id = ?').params(midnight.plusSeconds(20).atOffset(ZoneOffset.UTC), quote.id).update()

        when:
        RATES.text = 'USD.EUR=0.80'

        then:
        transfers.create(quote.id, midnight.plusSeconds(5)).status().name() == 'CANCELLED'
        balances(from) == [1000, 1000]
    }

    def "a limit of #limit is #status"() {
        expect:
        createQuote(order(newAccount(1000), 100) + [maxRateChangePercent: limit]).status == status

        where:
        limit | status
        0     | 201
        99.99 | 201
        100   | 400
        -1    | 400
        1.234 | 400
    }

    def "the same key with another limit is refused, and without one it returns the first quote"() {
        given:
        def body = order(newAccount(1000), 100)
        def first = createQuote(body + [maxRateChangePercent: 5], 'limit').body

        expect:
        createQuote(body + [maxRateChangePercent: 5.0], 'limit').body == first
        createQuote(body, 'limit').body == first
        createQuote(body + [maxRateChangePercent: 6], 'limit').status == 422
    }

    private BigDecimal clearing(String id) {
        jdbc.sql('''SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                    WHERE t.transfer_id = ? AND t.kind = 'POST' AND e.account_id = 'bank_clearing_EUR\'''').param(id).query(BigDecimal).single()
    }

    private String scheduled(String from, Map to, Map more = [:]) {
        def quoted = createQuote(order(from, 100) + [counterparty: to, paymentDate: today.plusDays(3).toString()] + more)
        def reply = createTransfer(quoted.body.id)
        assert reply.status == 201
        reply.body.id
    }

    private void sendDue(int daysFromNow) {
        transfers.findDue(today.plusDays(daysFromNow).atTime(12, 0).toInstant(ZoneOffset.UTC)).each { transfers.sendScheduled(it) }
    }
}
