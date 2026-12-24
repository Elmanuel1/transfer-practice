package com.example.ledger

import com.example.ledger.database.CutSocketFactory
import com.example.ledger.database.WriterConnection
import com.example.ledger.exception.DatabaseUrlException
import com.example.ledger.generated.*
import com.example.ledger.models.ledger.ClientId
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.models.ledger.Product
import com.example.ledger.services.ledger.LedgerService
import com.google.common.base.Throwables
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.health.v1.HealthGrpc
import org.springframework.boot.context.properties.bind.validation.BindValidationException
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.CannotGetJdbcConnectionException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.ConnectionProxy
import spock.lang.Timeout
import spock.util.concurrent.PollingConditions

import java.sql.Connection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Whole instances of the app, which start, lose their connection and stop, each test in a database of its own. */
@Timeout(60)
class WriterSpec extends LedgerSpecification {

    /** Without an annotation, so that Spring does not add it to the app that all the tests share. */
    static class BrokenLedger {
        @Bean
        @Primary
        LedgerService brokenLedger() {
            { lock, requests -> throw new OutOfMemoryError('on purpose') } as LedgerService
        }
    }

    def soon = new PollingConditions(timeout: 10, delay: 0.02)
    String name = "writer_${NEXT.incrementAndGet()}"
    List<TestApp> instances = []

    def setup() {
        JDBC.sql("CREATE DATABASE $name").update()
        LedgerDatabase.createTables(POSTGRES, name)
        dataSource = POSTGRES.getDatabase('postgres', name)
        jdbc = JdbcClient.create(dataSource)
    }

    def cleanup() {
        waitForTheStandby(false)
        instances*.close()
    }

    def "of two instances one writes, and the other takes over when it stops"() {
        given:
        def (first, second) = [writer(), start()]
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))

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
        balance(alice) == 60
        booksAreRight()
    }

    def "a writer that loses its connection while it is idle notices, and writes again with the balances of now"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def before = writerProcess()
        app.record(named('earlier', alice))

        when: 'someone else changes a balance that it has cached'
        jdbc.sql('UPDATE balances SET starting_balance = 200, balance = 200 WHERE account_id = ?').param(alice).update()
        jdbc.sql("SELECT pg_terminate_backend($before)").query(Boolean).single()

        then:
        soon.eventually { assert app.status() == ServingStatus.NOT_SERVING }
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        app.record(request(send: money(alice, BOB_OUTSIDE, 40))).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == 160
        writerProcess() != before
    }

    def "a connection that is cut during a save: no answer for all that wait, nothing saved, and the repeat is recorded"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))
        def row = lockedRow(alice)

        when:
        def call = CompletableFuture.supplyAsync { failure { app.record(request) } }
        waitingForARow(jdbc)
        def waiting = (1..600).collect { app.later(named("waiting_$it", alice)) }
        soon.eventually { assert app.waiting() == 600 }
        jdbc.sql("SELECT pg_terminate_backend(${writerProcess()})").query(Boolean).single()
        row.close()

        then:
        call.get(5, TimeUnit.SECONDS) == Status.Code.UNAVAILABLE
        waiting.every { one -> failureOf(one) == Status.Code.UNAVAILABLE }
        recorded() == []
        jdbc.sql('SELECT count(*) FROM ledger_transactions').query(Integer).single() == 0

        when:
        soon.eventually { assert app.status() == ServingStatus.SERVING }

        then:
        app.record(request).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == 60
    }

    def "a commit whose wait for the standby ends early by #how: saved, but no answer until the standby has it"() {
        given:
        jdbc.sql("ALTER DATABASE $name SET client_min_messages = error").update()
        def app = writer()
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))
        waitForTheStandby(true)

        when:
        def call = CompletableFuture.supplyAsync { failure { app.record(request) } }
        soon.eventually { assert waitsForTheStandby() }
        jdbc.sql("SELECT $how(${writerProcess()})").query(Boolean).single()

        then:
        call.get(5, TimeUnit.SECONDS) == Status.Code.UNAVAILABLE
        soon.eventually { assert recorded().size() == 1 }

        when: 'it is sent again, and the standby is still away'
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        def repeat = CompletableFuture.supplyAsync { app.record(request) }

        then:
        soon.eventually { assert waitsForTheStandby() }
        !repeat.done

        when: 'the standby is back'
        waitForTheStandby(false)

        then:
        repeat.get(5, TimeUnit.SECONDS).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == 60

        where:
        how << ['pg_cancel_backend', 'pg_terminate_backend']
    }

    def "a commit waits for the standby, whatever the default of the database, and an error does not"() {
        given:
        jdbc.sql("ALTER DATABASE $name SET synchronous_commit = off").update()
        def app = writer()
        def alice = newAccount(USD: 100)
        waitForTheStandby(true)

        expect:
        app.record(request(deliver: delivery(40))).outcome == Outcome.OUTCOME_ERROR

        when:
        def call = CompletableFuture.supplyAsync { app.record(request(send: money(alice, BOB_OUTSIDE, 40))) }

        then:
        soon.eventually { assert waitsForTheStandby() }
        !call.done

        cleanup:
        waitForTheStandby(false)
        call?.get(5, TimeUnit.SECONDS)
    }

    def "a row that someone else has locked fails the group, and the writer stays the writer"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def before = writerProcess()
        def row = lockedRow(alice)

        expect:
        failure { app.record(request(send: money(alice, BOB_OUTSIDE, 40))) } == Status.Code.UNAVAILABLE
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
        jdbc.sql("SELECT count(DISTINCT xmin::text) FROM ledger_transactions WHERE client_id LIKE 'other%'").query(Integer).single() == 1
        booksAreRight()
    }

    def "an instance that stops answers all that wait first"() {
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
        soon.eventually { assert failure { app.status() } == Status.Code.UNAVAILABLE }
        row.close()

        then:
        ([first] + others).every { it.get(10, TimeUnit.SECONDS).answer.outcome == Outcome.OUTCOME_RECORDED }
        stop.get(5, TimeUnit.SECONDS) == null
        balance(alice) == 299
        jdbc.sql("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND database = (SELECT oid FROM pg_database WHERE datname = '$name')")
                .query(Integer).single() == 0
    }

    def "when a save ends with an error of Java, the call fails, and the spare takes over"() {
        given:
        def broken = writer(BrokenLedger)
        def spare = start()
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))

        when:
        broken.record(request)

        then:
        def failed = thrown(StatusRuntimeException)
        failed.status.code == Status.Code.UNAVAILABLE
        soon.eventually { assert spare.status() == ServingStatus.SERVING }
        spare.record(request).outcome == Outcome.OUTCOME_RECORDED
    }

    def "when the network goes silent, the call fails, and the other instance takes over"() {
        given:
        def network = new SilentNetwork(POSTGRES.port)
        def app = start(url(network.server.localPort))
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        def spare = start()
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))

        when: 'PostgreSQL keeps the connection, because the network still answers for the app'
        network.silent = true
        def call = app.later(request)

        then:
        new PollingConditions(timeout: 20, delay: 0.05).eventually { assert spare.status() == ServingStatus.SERVING }
        failureOf(call) == Status.Code.UNAVAILABLE
        app.status() == ServingStatus.NOT_SERVING
        spare.record(request).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == 60

        cleanup:
        network?.close()
    }

    def "a send that never ends is cut, with and without TLS, and a writer that is frozen loses the lock"() {
        given: 'a group so large that it does not fit into the buffers of the network'
        def encryption = new Encryption()
        def group = (1..20_000).collect { new LedgerRequest.Return(new ClientId(Product.TRANSFER, "a_transfer_with_a_long_name_$it"), false) }
        def networks = (1..3).collect { new SilentNetwork(POSTGRES.port) }
        def blocked = ['disable', 'require', 'require'].withIndex().collect { tls, index ->
            new TestWriter(index + 1, url(networks[index].server.localPort) + "&sendBufferSize=4096&sslmode=$tls")
        }
        def frozen = new TestWriter(4, url(POSTGRES.port))

        expect:
        jdbc.sql('SELECT count(*) FROM pg_stat_ssl JOIN pg_stat_activity USING (pid) WHERE ssl AND datname = current_database() AND application_name = ?')
                .param('ledger-writer').query(Integer).single() >= 1

        when: 'the machine is gone in the middle of a statement'
        networks[0, 1]*.silentAfter = 100_000
        def saves = [
                { -> blocked[0].save(group) },
                { -> blocked[1].save(group) },
                { -> blocked[2].lock.commit { goodbyeThatHangs(blocked[2], networks[2]) } }]
        def seconds = atOnce(3) { index ->
            def began = System.nanoTime()
            def save = CompletableFuture.supplyAsync({ saves[index]() }, { Thread.ofPlatform().daemon().start(it) })
            try {
                save.get(20, TimeUnit.SECONDS)
            } catch (ExecutionException ignored) {
                return (System.nanoTime() - began) / 1e9
            }
        }

        then: 'each ends by itself, when the watchdog cuts it'
        seconds.every { it > 9 && it < 14 }

        when:
        blocked[1].lock.isHeld()

        then:
        thrown(CannotGetJdbcConnectionException)

        and: 'nobody has used the other one for as long'
        new PollingConditions(timeout: 5, delay: 0.05).eventually {
            assert jdbc.sql('SELECT pg_try_advisory_xact_lock(4)').query(Boolean).single()
        }

        cleanup:
        networks*.close()
        blocked*.close()
        frozen?.close()
        encryption?.close()
    }

    /** The network is full, and the driver gives up and closes, as after an answer that takes too long. */
    private static void goodbyeThatHangs(TestWriter writer, SilentNetwork network) {
        network.silent = true
        def raw = CutSocketFactory.OPENED[writer.lock.name].last()
        def sent = new AtomicLong()
        Thread.startDaemon {
            try {
                while (true) {
                    raw.outputStream.write(new byte[1024])
                    sent.addAndGet(1024)
                }
            } catch (IOException ignored) {
                // The watchdog has closed it.
            }
        }
        new PollingConditions(timeout: 5, delay: 0).eventually {
            def before = sent.get()
            sleep(200)
            assert before > 0 && sent.get() == before
        }
        (writer.connection.connection as ConnectionProxy).targetConnection.abort { it.run() }
        throw new IllegalStateException('closed')
    }

    def "the app does not start with the URL #address, and its password is not in the log"() {
        when:
        def (failed, log) = started("jdbc:postgresql://$address")

        then:
        Throwables.getRootCause(failed) instanceof DatabaseUrlException
        !Throwables.getStackTraceAsString(failed).contains('S3cret')
        !log.contains('S3cret')

        where:
        address << ['localhost:wrong/ledger?password=S3cret', 'localhost:5432?password=S3cret', 'ledger:S3cret@localhost:1/ledger',
                    'ledger:S3cret@localhost/ledger', 'ledger:S3/S3cret@localhost:1/ledger']
    }

    def "the password of a URL that works is not in the log, with #settings"() {
        when:
        def (failed, log) = started(url(POSTGRES.port) + '&password=S3cret&sslpassword=S3cret', *settings)

        then:
        failed == null
        log.contains('Started')
        !log.contains('S3cret')

        where:
        settings << [[], ['--logging.level.org.springframework.jdbc=debug']]
    }

    def "a URL that changes #setting is refused at the start"() {
        when:
        new WriterConnection(new DataSourceProperties(url: url(POSTGRES.port) + "&$setting=$value"), TestWriter.LIMITS)

        then:
        def refused = thrown(DatabaseUrlException)
        refused.message.contains(setting)

        where:
        setting              | value
        'socketFactory'      | 'javax.net.DefaultSocketFactory'
        'socketFactoryArg'   | 'another'
        'socketFactoryArg'   | ''
        'readOnly'           | 'true'
        'socketTimeout'      | '0'
        'connectTimeout'     | '0'
        'sslResponseTimeout' | '0'
        'gssResponseTimeout' | '0'
        'ApplicationName'    | 'other'
        'targetServerType'   | 'any'
    }

    def "a short limit for a statement in the URL does not stop the saves"() {
        when:
        def writer = new TestWriter(1, url(POSTGRES.port) + '&options=-c%20statement_timeout=1')

        then:
        JdbcClient.create(writer.connection).sql('SHOW statement_timeout').query(String).single() == '10s'

        cleanup:
        writer?.close()
    }

    def "the app does not start with a #limit of #value"() {
        when:
        def (failed, log) = started(url(POSTGRES.port), "--ledger.writer.$limit=$value")

        then:
        Throwables.getRootCause(failed) instanceof BindValidationException

        where:
        limit               | value
        'lock-timeout'      | '0s'
        'lock-timeout'      | '5s'
        'statement-timeout' | '1s'
        'idle-timeout'      | '0s'
        'idle-timeout'      | '1s'
        'idle-timeout'      | '1h'
        'batch-size'        | '0'
        'queue-size'        | '0'
        'cached-balances'   | '100'
    }

    def "a database that cannot save gets no writer"() {
        given:
        jdbc.sql("ALTER DATABASE $name SET default_transaction_read_only = on").update()
        def before = new HashSet(CutSocketFactory.OPENED.keySet())

        when:
        new TestWriter(1, url(POSTGRES.port))

        then:
        thrown(CannotGetJdbcConnectionException)

        and: 'nothing is left of what was tried'
        before.containsAll(CutSocketFactory.OPENED.keySet())
    }

    private String url(int port) {
        POSTGRES.getJdbcUrl(LedgerDatabase.APP, name).replace(":$POSTGRES.port/", ":$port/")
    }

    private TestApp start(String url, Class<?>... extra) {
        def app = new TestApp(url, [], *extra)
        instances << app
        app
    }

    private TestApp start(Class<?>... extra) {
        start(url(POSTGRES.port), extra)
    }

    private TestApp writer(Class<?>... extra) {
        def app = start(extra)
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        app
    }

    private static Status.Code failureOf(Future<?> call) {
        try {
            call.get(5, TimeUnit.SECONDS)
            return null
        } catch (ExecutionException failed) {
            return (failed.cause as StatusRuntimeException).status.code
        }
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
        request(send: money(sender, BOB_OUTSIDE, 1)).toBuilder().setClientId(id).build()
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

    private boolean waitsForTheStandby() {
        jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event = 'SyncRep'").query(Integer).single() == 1
    }

    /** With a standby that nobody has started, each commit that writes waits. The tests only read while it is so. */
    private static void waitForTheStandby(boolean wait) {
        def connection = DATABASE.connection
        connection.createStatement().execute("ALTER SYSTEM SET synchronous_standby_names = '${wait ? 'standby' : ''}'")
        connection.createStatement().execute('SELECT pg_reload_conf()')
        connection.close()
        new PollingConditions(timeout: 5, delay: 0.01).eventually {
            assert JDBC.sql('SHOW synchronous_standby_names').query(String).single() == (wait ? 'standby' : '')
        }
    }

    /** What stopped the app from starting, if anything, and all that it wrote. */
    private static List started(String url, String... settings) {
        def (out, err) = [System.out, System.err]
        def written = new ByteArrayOutputStream()
        def both = new PrintStream(written, true)
        System.out = both
        System.err = both
        try {
            new TestApp(url, settings.toList()).close()
            return [null, written.toString()]
        } catch (Exception failed) {
            return [failed, written.toString()]
        } finally {
            System.out = out
            System.err = err
        }
    }
}
