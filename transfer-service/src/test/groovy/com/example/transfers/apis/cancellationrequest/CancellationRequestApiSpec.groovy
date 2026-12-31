package com.example.transfers.apis.cancellationrequest

import com.example.ledger.LedgerAppRunner
import com.example.transfers.ApiSpecification
import com.example.transfers.SampleData

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class CancellationRequestApiSpec extends ApiSpecification {

    static final Map CUSTOMER = [code: 'CUST', description: 'Cancellation requested by the Debtor']

    static final Map OUR_ACCOUNT = [accountId: 'a new one']

    LocalDate today = LocalDate.now(ZoneOffset.UTC)

    def cleanup() {
        ledgerWorks()
    }

    def "a scheduled transfer #route is cancelled before its date, once, and all the money comes back"() {
        given:
        def account = newAccount(1000)
        def id = scheduled(account, receiver)

        when:
        def replies = (1..2).collect { cancel(id) }

        then: "it is not cancelled yet, and the customer sees that we work on it"
        replies*.status == [202, 202]
        replies*.body.unique() == [get("/transfers/$id").body]
        shown(id) == ['SCHEDULED', 'REQUESTED', null]
        balances(account) == [1000, 899]

        when: "the payment date comes before the money is back"
        transferService.sendScheduled(id, Instant.now())
        carryOut(id)

        then:
        shown(id) == ['CANCELLED', 'ACCEPTED', CUSTOMER]
        balances(account) == [1000, 1000]

        and: "asking again gets the same answer, and moves nothing"
        cancel(id).with { [it.status, it.body] } == [202, get("/transfers/$id").body]
        movements(id).size() == 4

        where:
        route            | receiver
        'through a bank' | SampleData.ADA_JSON
        'inside'         | OUR_ACCOUNT
    }

    def "cancelled many times at the same moment, the money comes back once"() {
        given:
        def account = newAccount(1000)
        def id = scheduled(account, SampleData.ADA_JSON)

        when:
        def replies = atTheSameMoment(8) { cancel(id) }
        atTheSameMoment(2) { carryOut(id) }

        then:
        replies*.status.unique() == [202]
        shown(id) == ['CANCELLED', 'ACCEPTED', CUSTOMER]
        balances(account) == [1000, 1000]
    }

    def "when a cancellation and the payment date #route meet, only one of them counts"() {
        given:
        def account = newAccount(10_000)
        def ids = (1..10).collect { scheduled(account, receiver) }

        when:
        def replies = ids.collect { id -> atTheSameMoment(2) { it == 0 ? cancel(id).status : transferService.sendScheduled(id, Instant.now()) }[0] }
        ids.each { carryOut(it) }

        then:
        replies.unique() == [202]
        def ends = ids.collect { shown(it) }
        ends.every { it in [['CANCELLED', 'ACCEPTED', CUSTOMER], [sent, wish, null]] }
        balances(account)[1] == 10_000 - 101 * ends.count { it[0] == sent }

        where:
        route            | receiver         | sent          | wish
        'through a bank' | SampleData.ADA_JSON | 'IN_PROGRESS' | 'REQUESTED'
        'inside'         | OUR_ACCOUNT      | 'COMPLETED'   | 'REJECTED'
    }

    def "cancelled #route before the ledger has answered, the money comes back once it was taken"() {
        given:
        def account = newAccount(1000)
        ledgerIsBroken()
        def id = days ? scheduled(account, receiver) : pendingTransfer(account, 100)

        expect:
        cancel(id).with { [it.status, it.body.status, it.body.cancellation] } == [202, days ? 'SCHEDULED' : 'IN_PROGRESS', 'REQUESTED']

        when:
        ledgerWorks()
        transferService.carryOut(id, Duration.ZERO, Duration.ofDays(1), Instant.now())
        transferService.sendScheduled(id, Instant.now())

        then: "no bank gets it"
        shown(id) == [days ? 'SCHEDULED' : 'IN_PROGRESS', 'REQUESTED', null]
        balances(account)[1] == 899

        when:
        carryOut(id)

        then:
        shown(id) == ['CANCELLED', 'ACCEPTED', CUSTOMER]
        balances(account) == [1000, 1000]

        where:
        route                      | days | receiver
        'for today'                | 0    | SampleData.ADA_JSON
        'for later through a bank' | 3    | SampleData.ADA_JSON
        'for later inside'         | 3    | OUR_ACCOUNT
    }

    def "cancelled before the ledger refuses it, it is rejected, and so is the cancellation"() {
        given:
        def account = newAccount(150)
        ledgerIsBroken()
        def id = pendingTransfer(account, 100)

        when:
        cancel(id)
        ledgerWorks()
        moveMoney(account, newAccount(0), 100)
        carryOut(id)

        then:
        get("/transfers/$id").body.with { [it.status, it.cancellation, it.failure.code] } == ['REJECTED', 'REJECTED', 'AM04']
        balances(account) == [49, 49]
        cancel(id).status == 409
    }

    def "cancelling a payment that a bank may have saves the wish, and when the bank says #answer it is #end"() {
        given:
        def account = newAccount(1000)
        def id = pendingTransfer(account, 100)

        when:
        def replies = (1..2).collect { cancel(id) }

        then: "no money moves before the bank has answered"
        replies.collect { [it.status, it.body.status, it.body.cancellation] }.unique() == [[202, 'IN_PROGRESS', 'REQUESTED']]
        balances(account) == [1000, 899]

        when:
        saveBankReport(id, answer)
        def whileTheMoneyMoves = cancel(id)
        carryOut(id)

        then:
        whileTheMoneyMoves.with { [it.status, it.body.cancellation] } == [202, meanwhile]
        get("/transfers/$id").body.with { [it.status, it.cancellation] } == [end, cancellation]
        balances(account) == [balance, balance]
        cancel(id).status == again

        where:
        answer      | meanwhile   | end         | cancellation | balance | again
        'PAID'      | 'REJECTED'  | 'SETTLED'   | 'REJECTED'   | 899     | 409
        'NOT_PAID'  | 'REJECTED'  | 'REJECTED'  | 'REJECTED'   | 1000    | 409
        'CANCELLED' | 'REQUESTED' | 'CANCELLED' | 'ACCEPTED'   | 1000    | 202
    }

    def "a payment to our own account for today cannot be stopped"() {
        given:
        def (from, to) = [newAccount(1000), newAccount(0)]
        ledgerIsBroken()
        def id = moveMoney(from, to, 100).body.id

        expect:
        cancel(id).with { [it.status, it.body.status, it.body.cancellation] } == [202, 'IN_PROGRESS', 'REJECTED']

        when:
        ledgerWorks()
        carryOut(id)

        then:
        shown(id) == ['COMPLETED', 'REJECTED', null]
        [balances(from), balances(to)] == [[899, 899], [100, 100]]
        cancel(id).status == 409
    }

    def "when the rate fell too far, it is cancelled anyway, and #who counts"() {
        given:
        def account = newAccount(1000)
        def id = scheduled(account, [accountId: newAccount(0, 'EUR')], [maxRateChangePercent: 5])
        setRates('USD.EUR': 0.50)
        transferService.sendScheduled(id, Instant.now())

        when:
        def inTime = who == 'the customer' ? cancel(id).status : 202
        carryOut(id)

        then:
        inTime == 202
        get("/transfers/$id").body.with { [it.status, it.cancellation, it.failure.code] } == ['CANCELLED', cancellation, reason]
        balances(account) == [1000, 1000]
        cancel(id).status == again

        where:
        who            | cancellation | reason         | again
        'the customer' | 'ACCEPTED'   | 'CUST'         | 202
        'the rate'     | null         | 'RATE_CHANGED' | 409
    }

    def "a returned payment cannot be cancelled, and one that does not exist is 404"() {
        given:
        def id = pendingTransfer(newAccount(1000), 100)
        ['PAID', 'RETURNED'].each { bankReports(id, it) }

        expect:
        cancel(id).status == 409
        get("/transfers/$id").body.with { [it.status, it.cancellation] } == ['RETURNED', null]
        cancel('unknown').status == 404
    }

    private Reply cancel(String id) {
        post("/transfers/$id/cancellation-requests", '')
    }

    private List<Object> shown(String id) {
        get("/transfers/$id").body.with { [it.status, it.cancellation, it.failure] }
    }

    private String scheduled(String from, Map to, Map more = [:]) {
        createTransfer(createQuote(order(from, 100) + [counterparty: to == OUR_ACCOUNT ? [accountId: newAccount(0)] : to, paymentDate: today.plusDays(3).toString()] + more).body.id).body.id
    }

    private static void ledgerIsBroken() {
        LedgerAppRunner.JDBC.sql('ALTER TABLE ledger_transactions ADD CONSTRAINT broken CHECK (FALSE) NOT VALID').update()
    }

    private static void ledgerWorks() {
        LedgerAppRunner.JDBC.sql('ALTER TABLE ledger_transactions DROP CONSTRAINT IF EXISTS broken').update()
    }
}
