package com.example.ledgerclient

import com.example.ledger.AppProcess
import com.example.ledger.LedgerAppRunner
import com.example.ledgerclient.models.accountbalance.AccountBalance
import com.example.ledgerclient.models.ledger.LedgerRequest
import com.example.ledgerclient.models.ledger.LedgerResult
import com.example.ledgerclient.models.ledger.Receiver
import com.example.transfers.models.bank.Bank
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.time.Duration

import static com.example.transfers.models.currency.Currency.EUR
import static com.example.transfers.models.currency.Currency.USD

/** The client with both real apps of the ledger, from the call to the entry. */
class LedgerAppRunnerSpec extends Specification {

    static final LedgerResult RECORDED = new LedgerResult.Recorded()

    @Shared
    @AutoCleanup
    TestCaller ledger = TestCaller.with(LedgerAppRunner.addresses())

    String alice = "acc_${UUID.randomUUID()}"
    String ben = "acc_${UUID.randomUUID()}"

    def setup() {
        LedgerAppRunner.openAccount(alice, [USD: 100.00, EUR: 0.00])
        LedgerAppRunner.openAccount(ben, [EUR: 5.00])
    }

    def cleanup() {
        LedgerAppRunner.booksAreRight()
    }

    def "a payment to another customer moves the money once, and both see it in their entries"() {
        given:
        def payment = new LedgerRequest.Pay(alice, 50.00, 0.50, USD, ben, 46.00, EUR)

        expect: "the second call is a repeat"
        ledger.record("tr_$alice", payment) == RECORDED
        ledger.record("tr_$alice", payment) == RECORDED
        balances(alice) == [EUR: [0.00, 0.00], USD: [49.50, 49.50]]
        balances(ben) == [EUR: [51.00, 51.00]]
        entries(alice) == [['Fee', -0.50, USD], ['Sent', -50.00, USD]]
        entries(ben) == [['Received', 46.00, EUR]]
    }

    def "a payment through a bank takes the money at once, and posts it when the bank has paid"() {
        given:
        def bob = new Receiver.Outside('Bob', 'Bobs bank', '0123456789')

        when:
        ledger.record("tr_$alice", new LedgerRequest.Send(alice, 50.00, 0.50, USD, bob, EUR, Bank.PARTNER))

        then:
        balances(alice).USD == [49.50, 100.00]

        when:
        ledger.record("tr_$alice", new LedgerRequest.Deliver(46.00, EUR, Bank.PARTNER))

        then:
        balances(alice).USD == [49.50, 49.50]
    }

    def "a payment with too little money is refused, and moves no money"() {
        expect:
        ledger.record("tr_$alice", new LedgerRequest.Pay(alice, 100.00, 1.00, USD, ben, 92.00, EUR)) ==
                new LedgerResult.Refused(LedgerResult.Reason.INSUFFICIENT_FUNDS)
        balances(alice).USD == [100.00, 100.00]
        balances(ben).EUR == [5.00, 5.00]
        entries(alice) == []
        entries(ben) == []
    }

    def "the test customers have an account, with money in #money.keySet()"() {
        expect:
        balances(id).collectEntries { currency, amounts -> [currency, amounts[0]] } == money

        where:
        id      | money
        'acc_1' | [USD: 1000.00, EUR: 200.00]
        'acc_2' | [USD: 50.00]
        'acc_3' | [CAD: 500.00]
        'acc_4' | [EUR: 200.00]
    }

    def "an app that cannot start says why at once"() {
        given:
        def start = System.nanoTime()

        when:
        new AppProcess('ledger.reader.jar', 'jdbc:postgresql://ledger@localhost/ledger').port()

        then:
        def failed = thrown(IllegalStateException)
        failed.message.contains('ledger.reader.jar stopped')
        failed.message.contains('spring.datasource.password')
        Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(50)
    }

    /** Available and posted, by currency. */
    private Map<String, List<BigDecimal>> balances(String account) {
        List<AccountBalance> found = ledger.findBalancesWithPosted(account)
        assert ledger.findBalances(account)*.available == found*.available
        found.collectEntries { [it.currency.name(), [it.available, it.posted.get()]] }
    }

    private List<List> entries(String account) {
        ledger.findEntries(account, 0).collect { [it.description, it.amount, it.currency] }
    }
}
