package com.example.ledger

import com.example.ledger.config.AppStop
import com.example.ledger.generated.*
import com.example.ledger.services.ledger.LedgerService
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.health.v1.HealthGrpc
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.simple.JdbcClient
import spock.util.concurrent.PollingConditions

import java.sql.Connection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Whole copies of the app, which start, lose their connection and stop, each test in a database of its own. */
class WriterSpec extends LedgerSpecification {

    static final AtomicInteger STOPS = new AtomicInteger()

    @TestConfiguration
    static class CountStops {
        @Bean
        @Primary
        AppStop countStops() {
            { -> STOPS.incrementAndGet() } as AppStop
        }
    }

    @TestConfiguration
    static class BrokenLedger {
        @Bean
        @Primary
        LedgerService brokenLedger() {
            { lock, requests -> throw new OutOfMemoryError('on purpose') } as LedgerService
        }
    }

    def soon = new PollingConditions(timeout: 10, delay: 0.02)
    String name = "writer_${NEXT.incrementAndGet()}"
    List<TestApp> copies = []

    def setup() {
        JDBC.sql("CREATE DATABASE $name").update()
        dataSource = POSTGRES.getDatabase('postgres', name)
        jdbc = JdbcClient.create(dataSource)
        STOPS.set(0)
    }

    def cleanup() {
        waitForTheCopy(false)
        copies*.close()
    }

    def "of two copies one writes, and the other takes over when it stops"() {
        given:
        def (first, second) = [writer(), start()]
        def alice = newAccount(USD: 100)
        def request = request(hold: payment(alice, BANK, 40))

        expect:
        first.record(request).outcome == Outcome.OUTCOME_RECORDED
        failure { second.record(request) } == Status.Code.UNAVAILABLE
        second.status() == ServingStatus.NOT_SERVING
        second.status('') == ServingStatus.SERVING

        when:
        first.close()

        then:
        soon.eventually { assert second.status() == ServingStatus.SERVING }
        second.record(request).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == [100, 40]
        booksAreRight()
    }

    def "a writer that loses its connection while it is idle notices, and writes again"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def before = writerProcess()

        when:
        jdbc.sql("SELECT pg_terminate_backend($before)").query(Boolean).single()

        then:
        soon.eventually { assert app.status() == ServingStatus.NOT_SERVING }
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        app.record(request(hold: payment(alice, BANK, 40))).outcome == Outcome.OUTCOME_RECORDED
        writerProcess() != before
    }

    def "a connection that is cut during a save: no answer, nothing saved, and the repeat is recorded"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def request = request(hold: payment(alice, BANK, 40))
        def row = lockedRow(alice)

        when:
        def call = CompletableFuture.supplyAsync { failure { app.record(request) } }
        waitingForARow(jdbc)
        jdbc.sql("SELECT pg_terminate_backend(${writerProcess()})").query(Boolean).single()
        row.close()

        then:
        call.get(5, TimeUnit.SECONDS) == Status.Code.UNAVAILABLE
        recorded() == []

        when:
        soon.eventually { assert app.status() == ServingStatus.SERVING }

        then:
        app.record(request).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == [100, 40]
    }

    def "a commit whose wait for the copy ends early by #how: saved, but no answer until the copy has it"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def request = request(hold: payment(alice, BANK, 40))
        waitForTheCopy(true)

        when:
        def call = CompletableFuture.supplyAsync { failure { app.record(request) } }
        soon.eventually { assert waitsForTheCopy() }
        jdbc.sql("SELECT $how(${writerProcess()})").query(Boolean).single()

        then:
        call.get(5, TimeUnit.SECONDS) == Status.Code.UNAVAILABLE
        soon.eventually { assert recorded() == ['HOLD'] }

        when: 'it is sent again, and the copy is still away'
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        def repeat = CompletableFuture.supplyAsync { app.record(request) }

        then:
        soon.eventually { assert waitsForTheCopy() }
        !repeat.done

        when: 'the copy is back'
        waitForTheCopy(false)

        then:
        repeat.get(5, TimeUnit.SECONDS).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == [100, 40]

        where:
        how << ['pg_cancel_backend', 'pg_terminate_backend']
    }

    def "a commit waits for the copy, whatever the default of the database, and an error does not"() {
        given:
        jdbc.sql("ALTER DATABASE $name SET synchronous_commit = off").update()
        def app = writer()
        def alice = newAccount(USD: 100)
        waitForTheCopy(true)

        expect:
        app.record(request(post: Post.defaultInstance)).outcome == Outcome.OUTCOME_ERROR

        when:
        def call = CompletableFuture.supplyAsync { app.record(request(hold: payment(alice, BANK, 40))) }

        then:
        soon.eventually { assert waitsForTheCopy() }
        !call.done

        cleanup:
        waitForTheCopy(false)
        call?.get(5, TimeUnit.SECONDS)
    }

    def "a row that someone else has locked fails the group, and the writer stays the writer"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def before = writerProcess()
        def row = lockedRow(alice)

        expect:
        failure { app.record(request(hold: payment(alice, BANK, 40))) } == Status.Code.UNAVAILABLE
        writerProcess() == before
        app.status() == ServingStatus.SERVING

        cleanup:
        row?.close()
    }

    def "what waits while a group is saved goes together, and a caller that has gone does not stop the others"() {
        given:
        def app = writer()
        def (alice, bob) = [newAccount(USD: 1000), newAccount(USD: 1000)]
        def row = lockedRow(alice)
        def first = app.later(named('first', alice))
        waitingForARow(jdbc)

        when:
        def gone = app.later(named('gone', bob))
        def others = (1..30).collect { app.later(named("other_$it", bob)) }
        soon.eventually { assert app.waiting() == 31 }
        gone.cancel(true)
        row.close()

        then:
        ([first] + others).every { it.get(5, TimeUnit.SECONDS).answer.outcome == Outcome.OUTCOME_RECORDED }
        jdbc.sql("SELECT count(DISTINCT xmin::text) FROM ledger_transactions WHERE transfer_id LIKE 'other%'").query(Integer).single() == 1
        booksAreRight()
    }

    def "a copy that stops answers all that wait first"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 1000)
        def row = lockedRow(alice)
        def first = app.later(named('first', alice))
        waitingForARow(jdbc)
        def others = (1..700).collect { app.later(named("other_$it", alice)) }
        soon.eventually { assert app.waiting() == 700 }

        when:
        def stop = CompletableFuture.runAsync { app.context.close() }
        sleep(200)
        row.close()

        then:
        ([first] + others).every { it.get(10, TimeUnit.SECONDS).answer.outcome == Outcome.OUTCOME_RECORDED }
        stop.get(5, TimeUnit.SECONDS) == null
        STOPS.get() == 0
        balance(alice) == [1000, 701]
        jdbc.sql("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND database = (SELECT oid FROM pg_database WHERE datname = '$name')")
                .query(Integer).single() == 0
    }

    def "when the thread that saves is broken, the app stops, and the spare takes over"() {
        given:
        def broken = writer(BrokenLedger)
        def spare = start()
        def alice = newAccount(USD: 100)
        def request = request(hold: payment(alice, BANK, 40))

        when:
        broken.later(request)

        then:
        soon.eventually { assert STOPS.get() == 1 }
        broken.status() == ServingStatus.NOT_SERVING
        soon.eventually { assert spare.status() == ServingStatus.SERVING }
        spare.record(request).outcome == Outcome.OUTCOME_RECORDED
    }

    private TestApp start(Class<?>... extra) {
        def app = new TestApp(POSTGRES.getJdbcUrl('postgres', name), CountStops, *extra)
        copies << app
        app
    }

    private TestApp writer(Class<?>... extra) {
        def app = start(extra)
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        app
    }

    private static Status.Code failure(Closure<?> call) {
        try {
            call()
            return null
        } catch (StatusRuntimeException failed) {
            return failed.status.code
        }
    }

    private RecordRequest named(String id, String sender) {
        request(hold: payment(sender, BANK, 1)).toBuilder().setTransferId(id).build()
    }

    private Connection lockedRow(String account) {
        def other = dataSource.connection
        other.autoCommit = false
        other.createStatement().execute("SELECT * FROM balances WHERE account_id = '$account' FOR UPDATE")
        other
    }

    private int writerProcess() {
        jdbc.sql("""SELECT a.pid FROM pg_stat_activity a JOIN pg_locks l ON l.pid = a.pid AND l.locktype = 'advisory' AND l.granted
                WHERE a.datname = current_database() AND a.application_name = 'ledger-writer' GROUP BY a.pid""").query(Integer).single()
    }

    private boolean waitsForTheCopy() {
        jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event = 'SyncRep'").query(Integer).single() == 1
    }

    /** With a copy that nobody has started, each commit that writes waits. The tests only read while it is so. */
    private static void waitForTheCopy(boolean wait) {
        def connection = DATABASE.connection
        connection.createStatement().execute("ALTER SYSTEM SET synchronous_standby_names = '${wait ? 'copy' : ''}'")
        connection.createStatement().execute('SELECT pg_reload_conf()')
        connection.close()
        new PollingConditions(timeout: 5, delay: 0.01).eventually {
            assert JDBC.sql('SHOW synchronous_standby_names').query(String).single() == (wait ? 'copy' : '')
        }
    }
}
