package com.example.ledgerreader

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.generated.Return
import com.example.transfers.database.PostgresServer
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture

class FindBalancesSpec extends ReaderSpecification {

    static final Return NOT_DELIVERED = Return.defaultInstance
    static final Return AFTER_DELIVER = Return.newBuilder().setAfterDeliver(true).build()

    @Autowired
    MeterRegistry registry

    def "gives one balance for each currency, with its decimals"() {
        given:
        def alice = newAccount(USD: 100, JPY: 5000, KWD: 1.5)

        expect:
        balances(alice, false) == [['JPY', '5000'], ['KWD', '1.500'], ['USD', '100.00']]
        balances(alice) == [['JPY', '5000', '5000'], ['KWD', '1.500', '1.500'], ['USD', '100.00', '100.00']]
    }

    def "an unknown account has no balances"() {
        expect:
        balances('acc_unknown', withPosted) == []

        where:
        withPosted << [true, false]
    }

    def "a payment counts as posted until it is delivered or given back: #then, fee #fee, in #currency"() {
        given:
        def alice = newAccount(USD: 100, EUR: 7)

        when:
        ledger.record(transfer, send: toBob(alice, 40, fee, currency))

        then:
        balances(alice) == [['EUR', '7.00', '7.00'], ['USD', sent, '100.00']]

        when:
        steps(currency).each { ledger.record(it, transfer) }

        then:
        balances(alice) == [['EUR', '7.00', '7.00'], ['USD', after, after]]

        where:
        [then, steps, fee, currency, sent, after] << [
                ['delivered', { [[deliver: delivery(30, it)]] }, 0, 'EUR', '60.00', '60.00'],
                ['delivered', { [[deliver: delivery(40, it)]] }, 1, 'USD', '59.00', '59.00'],
                ['not delivered', { [[return: NOT_DELIVERED]] }, 0, 'USD', '60.00', '100.00'],
                ['not delivered', { [[return: NOT_DELIVERED]] }, 1, 'EUR', '59.00', '100.00'],
                ['given back after deliver', { [[deliver: delivery(40, it)], [return: AFTER_DELIVER]] }, 0, 'USD', '60.00', '100.00'],
                ['given back after deliver', { [[deliver: delivery(30, it)], [return: AFTER_DELIVER]] }, 1, 'EUR', '59.00', '99.00']]
    }

    def "a payment to another customer is posted at once, in the currency of each"() {
        given:
        def alice = newAccount(USD: 100)
        def bob = newAccount(EUR: 0)

        when:
        ledger.record(transfer, pay: payment(alice, bob, 40, 1, 30, 'EUR'))

        then:
        balances(alice) == [['USD', '59.00', '59.00']]
        balances(bob) == [['EUR', '30.00', '30.00']]
    }

    def "money on its way to another customer counts for the sender only, until it is delivered"() {
        given:
        def alice = newAccount(USD: 100)
        def bob = newAccount(EUR: 5)
        def send = toBob(alice, 40, 1, 'EUR').toBuilder().setReceiverAccountId(bob).setPayingBank('').build()

        when:
        ledger.record(transfer, send: send)

        then:
        balances(alice) == [['USD', '59.00', '100.00']]
        balances(bob) == [['EUR', '5.00', '5.00']]

        when:
        ledger.record(transfer, deliver: delivery(30, 'EUR').toBuilder().setPaidByBank('').build())

        then:
        balances(alice) == [['USD', '59.00', '59.00']]
        balances(bob) == [['EUR', '35.00', '35.00']]
    }

    def "an error that a person must fix is not called a database that did not answer"() {
        given:
        def alice = newAccount(USD: 100)
        def log = new ListAppender<ILoggingEvent>()
        def reader = LoggerFactory.getLogger('com.example.ledgerreader') as Logger

        when:
        jdbc.sql(broken.formatted(alice)).update()
        log.start()
        reader.addAppender(log)

        then:
        statusOf { balances(alice, false) } == Status.Code.INTERNAL
        log.list*.level == [Level.ERROR]

        cleanup:
        reader?.detachAppender(log)
        jdbc.sql(repaired.formatted(alice)).update()

        where:
        broken                                                              | repaired
        "UPDATE balances SET currency = 'XXX' WHERE account_id = '%s'"      | "UPDATE balances SET currency = 'USD' WHERE account_id = '%s'"
        'REVOKE SELECT ON balances FROM ledger_reader -- %s'                | 'GRANT SELECT ON balances TO ledger_reader -- %s'
    }

    def "only payments that still wait count, and only those of this account"() {
        given:
        def alice = newAccount(USD: 100)
        def carol = newAccount(USD: 100)

        when:
        ledger.record("${transfer}_1", send: toBob(alice, 10, 1))
        ledger.record("${transfer}_2", send: toBob(alice, 20, 2))
        ledger.record("${transfer}_2", deliver: delivery(20))
        ledger.record("${transfer}_3", send: toBob(alice, 30, 3))
        ledger.record("${transfer}_4", send: toBob(carol, 5))

        then:
        balances(alice) == [['USD', '34.00', '78.00']]
        balances(carol) == [['USD', '95.00', '100.00']]
    }

    def "a value that is not an account id is refused, and is not in the error"() {
        when:
        balances(value)

        then:
        def refused = thrown(StatusRuntimeException)
        refused.status.code == Status.Code.INVALID_ARGUMENT
        refused.status.description == 'The reader does not accept the ACCOUNT_ID'

        where:
        value << ['', 'Bob Smith', 'a' * 65, 'acc\0']
    }

    def "with too many reads of the posted balance at a time, one more is refused, and all other reads go on"() {
        given: 'a lock on the transactions, which only the posted balance reads'
        def alice = newAccount(USD: 100)
        def lock = PostgresServer.dataSource().connection
        lock.autoCommit = false
        lock.createStatement().execute('LOCK TABLE ledger_transactions IN ACCESS EXCLUSIVE MODE')

        when:
        def slow = (1..2).collect { CompletableFuture.supplyAsync { statusOf { balances(alice) } } }
        new PollingConditions(timeout: 5, delay: 0.01).eventually {
            assert jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND usename = 'ledger_reader'").query(Integer).single() == 2
        }
        def more = (1..10).collect { statusOf { balances(alice) } }

        then:
        more.every { it == Status.Code.RESOURCE_EXHAUSTED }
        balances(alice, false) == [['USD', '100.00']]

        and: 'PostgreSQL stops the slow ones'
        slow*.get() == [Status.Code.UNAVAILABLE] * 2

        when:
        lock.rollback()

        then:
        balances(alice) == [['USD', '100.00', '100.00']]

        cleanup:
        lock.close()
    }

    def "both balances of an account with 100,000 of 200,000 entries come in the time that a caller waits"() {
        given:
        def alice = newAccount(USD: 100)
        addDelivered(newAccount(USD: 100), 100_000)
        addDelivered(alice, 100_000)
        ledger.record(transfer, send: toBob(alice, 40, 1))

        when:
        def millis = (1..5).collect {
            def started = System.nanoTime()
            assert balances(alice) == [['USD', '59.00', '100.00']]
            (System.nanoTime() - started).intdiv(1_000_000)
        }

        then:
        millis.sort()[2] < 200
    }

    def "calls and connections are measured"() {
        when:
        balances(newAccount(USD: 100))

        then:
        new PollingConditions(timeout: 5).eventually {
            assert registry.find('grpc.server').timers().any { it.id.tags*.value.contains('FindBalances') && it.takeSnapshot().histogramCounts().length == 13 }
        }
        registry.get('hikaricp.connections.max').gauge().value() == 5
        registry.get('hikaricp.connections.active').gauge()
    }
}
