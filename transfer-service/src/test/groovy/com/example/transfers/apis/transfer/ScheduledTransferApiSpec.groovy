package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification
import com.example.transfers.Samples
import com.example.transfers.exception.MissingExchangeRateException
import com.example.transfers.models.transfer.WaitingTransfer
import org.springframework.beans.factory.annotation.Autowired

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ScheduledTransferApiSpec extends ApiSpecification {

    LocalDate today = LocalDate.now(ZoneOffset.UTC)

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
        2.times { sendAndCarryOut(id) }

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
        atTheSameMoment(4) { sendAndCarryOut(id) }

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
        setRates('USD.EUR': rate)
        2.times { sendAndCarryOut(id) }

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
        setRates('USD.EUR': 0.90)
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
        setRates('USD.EUR': 0.50)
        sendAndCarryOut(id)

        then:
        get("/transfers/$id").body.status == 'CANCELLED'
        balances(account) == [1000, 1000]
        bankEvent(id, 'SETTLED').status == 404
    }

    def "a rate of #rate on the day is decided once: it waits for #request, and no later rate changes that"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0, 'EUR')
        def id = scheduled(from, [accountId: to], [maxRateChangePercent: 5])

        when: "the ledger did nothing yet"
        setRates('USD.EUR': rate)
        sendDue(3)
        def waiting = transfers.find(id) as WaitingTransfer

        then:
        waiting.request().name() == request
        get("/transfers/$id").body.with { [it.status, it.exchangeRate, it.failure] } == ['SCHEDULED', used, null]
        [balances(from), balances(to)] == [[1000, 899], [0, 0]]

        when: "another rate, and a scheduler that read its list before the first one decided"
        setRates('USD.EUR': later)
        transfers.sendScheduled(id, Instant.now())

        then:
        transfers.findDue(today.plusDays(3).atTime(12, 0).toInstant(ZoneOffset.UTC)).every { it != id }
        transfers.find(id) == waiting

        when:
        carryOut(id)

        then:
        get("/transfers/$id").body.with { [it.status, it.exchangeRate] } == [status, used]
        [balances(from), balances(to)] == [[left, left], [received, received]]

        where:
        rate | later | request   | used | status      | left | received
        0.90 | 0.95  | 'DELIVER' | 0.90 | 'COMPLETED' | 899  | 90
        0.90 | 0.50  | 'DELIVER' | 0.90 | 'COMPLETED' | 899  | 90
        0.50 | 0.92  | 'RETURN'  | 0.92 | 'CANCELLED' | 1000 | 0
    }

    def "a rate within the limit that leaves the receiver nothing gives the money back"() {
        given:
        setRates('USD.EUR': 1)
        def from = newAccount(1000)
        def id = scheduled(from, [accountId: newAccount(0, 'EUR')], [amount: 0.01, maxRateChangePercent: 5])

        when:
        setRates('USD.EUR': 0.99)
        sendAndCarryOut(id)

        then:
        get("/transfers/$id").body.with { [it.status, it.receivedAmount] } == ['CANCELLED', 0.01]
        balances(from) == [1000, 1000]
    }

    def "without a limit, the price of the quote stays, also when there is no rate on the day"() {
        given:
        def to = newAccount(0, 'EUR')
        def id = scheduled(newAccount(1000), [accountId: to])

        when:
        setRates([:])
        sendAndCarryOut(id)

        then:
        get("/transfers/$id").body.status == 'COMPLETED'
        balances(to) == [92, 92]
    }

    def "with a limit and no rate on the day, it waits with the money held, and is sent when the rate is back"() {
        given:
        def from = newAccount(1000)
        def id = scheduled(from, [accountId: newAccount(0, 'EUR')], [maxRateChangePercent: 5])

        when:
        setRates([:])
        sendDue(3)

        then:
        thrown(MissingExchangeRateException)
        get("/transfers/$id").body.status == 'SCHEDULED'
        balances(from) == [1000, 899]

        when:
        setRates('USD.EUR': 0.92)
        sendAndCarryOut(id)

        then:
        get("/transfers/$id").body.status == 'COMPLETED'
    }

    def "sent today, the quoted price counts, also with a limit of 5% and a rate of #rate"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0, 'EUR')
        def quote = createQuote(order(from, 100) + [counterparty: [accountId: to], maxRateChangePercent: 5]).body

        when:
        setRates('USD.EUR': rate)
        def transfer = createTransfer(quote.id).body

        then:
        [transfer.status, transfer.exchangeRate] == ['COMPLETED', 0.92]
        [balances(from), balances(to)] == [[899, 899], [92, 92]]

        where:
        rate << [0.80, 1.10]
    }

    def "a quote for tomorrow that is used just after midnight, while it is valid, keeps its price"() {
        given:
        def to = newAccount(0, 'EUR')
        def tomorrow = today.plusDays(1)
        def quote = createQuote(order(newAccount(1000), 100) + [counterparty: [accountId: to], maxRateChangePercent: 5, paymentDate: tomorrow.toString()]).body
        def midnight = tomorrow.atStartOfDay().atOffset(ZoneOffset.UTC)
        jdbc.sql('UPDATE quotes SET expires_at = ? WHERE id = ?').params(midnight.plusSeconds(20), quote.id).update()

        when:
        setRates('USD.EUR': 0.80)
        def transfer = transfers.create(quote.id, midnight.plusSeconds(5).toInstant())

        then:
        transfer.status().name() == 'COMPLETED'
        balances(to) == [92, 92]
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

    def "the same key with the same limit returns the first quote, and with another one or none it is refused"() {
        given:
        def body = order(newAccount(1000), 100)
        def first = createQuote(body + [maxRateChangePercent: 5], 'limit').body

        expect:
        createQuote(body + [maxRateChangePercent: 5.0], 'limit').body == first
        createQuote(body, 'limit').status == 422
        createQuote(body + [maxRateChangePercent: 6], 'limit').status == 422
    }

    private BigDecimal clearing(String id) {
        jdbc.sql('''SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                    WHERE t.transfer_id = ? AND t.kind = 'POST' AND e.account_id = 'bank_clearing_PARTNER_EUR\'''').param(id).query(BigDecimal).single()
    }

    private String scheduled(String from, Map to, Map more = [:]) {
        def quoted = createQuote(order(from, 100) + [counterparty: to, paymentDate: today.plusDays(3).toString()] + more)
        def reply = createTransfer(quoted.body.id)
        assert reply.status == 201
        reply.body.id
    }

    private void sendDue(int daysFromNow) {
        transfers.findDue(today.plusDays(daysFromNow).atTime(12, 0).toInstant(ZoneOffset.UTC)).each { transfers.sendScheduled(it, Instant.now()) }
    }

    // On the day, and then transfer-consumer moves the money. It is another app, so its work is done here.
    private void sendAndCarryOut(String id) {
        sendDue(3)
        carryOut(id)
    }
}
