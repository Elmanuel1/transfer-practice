package com.example.ledger

import ch.qos.logback.classic.Level
import com.example.ledger.database.WriterConnection
import com.example.transfers.exception.DatabaseUrlException
import com.example.ledger.generated.*
import com.example.ledger.models.ledger.ClientId
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.models.ledger.Product
import com.example.ledger.services.ledger.LedgerService
import com.example.transfers.database.PostgresServer
import com.google.common.base.Throwables
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.health.v1.HealthGrpc
import org.slf4j.LoggerFactory
import org.springframework.boot.json.JsonParserFactory
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.context.properties.bind.validation.BindValidationException
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.CannotGetJdbcConnectionException
import org.springframework.jdbc.core.simple.JdbcClient
import spock.lang.Timeout
import spock.util.concurrent.PollingConditions

import java.sql.Connection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Whole instances of the app, which start, lose their connection and stop, each test in a database of its own. */
@Timeout(60)
class WriterSpec extends LedgerSpecification {

    /** Without an annotation, so that Spring does not add it to the app that all the tests share. */
    static class BrokenLedger {
        @Bean
        @Primary
        LedgerService brokenLedger() {
            { lock, questions -> throw new OutOfMemoryError('on purpose') } as LedgerService
        }
    }

    def soon = new PollingConditions(timeout: 10, delay: 0.02)
    String name = "writer_${NEXT.incrementAndGet()}"
    List<TestApp> instances = []

    def setup() {
        JDBC.sql("CREATE DATABASE $name").update()
        LedgerDatabase.createTables(name)
        dataSource = PostgresServer.dataSource(name)
        jdbc = JdbcClient.create(dataSource)
    }

    def cleanup() {
        waitForTheStandby(false)
        instances*.close()
    }

    def "of two instances one writes, and the other takes over when it stops"() {
        given:
        def first = writer()
        def log = new LogCapture()
        def second = start()
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))

        expect:
        first.record(request).outcome == Outcome.OUTCOME_RECORDED
        failure { second.record(request) } == Status.Code.UNAVAILABLE
        second.status() == ServingStatus.NOT_SERVING
        second.status('') == ServingStatus.SERVING
        [first, second]*.writerActive() == [1, 0]
        soon.eventually { assert log.all.count { it.formattedMessage.contains('is the spare') } == 1 }

        when:
        first.close()

        then:
        soon.eventually { assert second.status() == ServingStatus.SERVING }
        second.writerActive() == 1
        second.record(request).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == 60
        booksAreRight()

        cleanup:
        log?.close()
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
        def log = new LogCapture()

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
        soon.eventually { assert log.of(Level.WARN).size() == 1 }
        log.of(Level.ERROR).empty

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
        def process = writerProcess()

        when:
        def call = CompletableFuture.supplyAsync { failure { app.record(request) } }
        soon.eventually { assert waitsForTheStandby() }
        jdbc.sql("SELECT $how(${writerProcess()})").query(Boolean).single()

        then: 'a writer that keeps the lock tries again by itself, so its caller waits too'
        soon.eventually { assert recorded().size() == 1 }
        keepsTheLock ? !call.done : call.get(5, TimeUnit.SECONDS) == Status.Code.UNAVAILABLE

        when: 'it is sent again, and the standby is still away'
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        def repeat = CompletableFuture.supplyAsync { app.record(request) }

        then:
        soon.eventually { assert waitsForTheStandby() }
        !repeat.done
        (writerProcess() == process) == keepsTheLock

        when: 'the standby is back'
        waitForTheStandby(false)

        then:
        repeat.get(5, TimeUnit.SECONDS).outcome == Outcome.OUTCOME_RECORDED
        call.get(5, TimeUnit.SECONDS) == (keepsTheLock ? null : Status.Code.UNAVAILABLE)
        balance(alice) == 60

        where:
        how                    | keepsTheLock
        'pg_cancel_backend'    | true
        'pg_terminate_backend' | false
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

    def "to confirm waits for the standby when the request is #what, and not when it is missing"() {
        given:
        def app = writer()
        def request = request(send: money(newAccount(USD: 100), BOB_OUTSIDE, amount))
        app.record(request)
        waitForTheStandby(true)

        expect:
        app.confirm(request.toBuilder().setClientId('missing').build()).outcome == Outcome.OUTCOME_MISSING

        when:
        def call = CompletableFuture.supplyAsync { app.confirm(request) }

        then:
        soon.eventually { assert waitsForTheStandby() }
        !call.done

        when:
        waitForTheStandby(false)

        then:
        call.get(5, TimeUnit.SECONDS).outcome == outcome

        cleanup:
        waitForTheStandby(false)

        where:
        what       | amount | outcome
        'recorded' | 40     | Outcome.OUTCOME_RECORDED
        'refused'  | 400    | Outcome.OUTCOME_REFUSED
    }

    def "to confirm on an instance that is not the writer gets no answer for each request, and the call does not fail"() {
        given:
        writer()
        def spare = start()

        expect:
        spare.confirm(request(send: money(newAccount(USD: 100), BOB_OUTSIDE, 40))).outcome == Outcome.OUTCOME_UNSPECIFIED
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
        soon.eventually { assert app.cancelled() == 1 }
        row.close()

        then:
        ([first] + others).every { it.get(5, TimeUnit.SECONDS).answer.outcome == Outcome.OUTCOME_RECORDED }
        jdbc.sql("SELECT count(DISTINCT xmin::text) FROM ledger_transactions WHERE client_id LIKE 'other%'").query(Integer).single() == 1
        recorded('gone') == []
        booksAreRight()
    }

    def "when another connection has the writer lock, the log says so, and this instance waits for the lock"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))
        def log = new LogCapture()

        when: 'as behind a pooler, which gave this writer another connection'
        JdbcClient.create(app.context.getBean(WriterConnection)).sql('SELECT pg_advisory_unlock(7001)').query(Boolean).single()
        def other = dataSource.connection
        other.createStatement().execute('SELECT pg_advisory_lock(7001)')

        then:
        failure { app.record(request) } == Status.Code.UNAVAILABLE
        soon.eventually { assert app.status() == ServingStatus.NOT_SERVING }
        soon.eventually { assert log.of(Level.WARN).any { it.formattedMessage.contains('another connection has the writer lock') } }
        recorded() == []

        when:
        other.close()

        then:
        soon.eventually { assert app.status() == ServingStatus.SERVING }
        app.record(request).outcome == Outcome.OUTCOME_RECORDED
        balance(alice) == 60

        cleanup:
        log?.close()
        other?.close()
    }

    def "a request whose deadline passes in the queue is dropped, and the repeat is recorded"() {
        given:
        def app = writer()
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 100)]
        def row = lockedRow(alice)
        def first = app.later(named('first', alice))
        waitingForARow(jdbc)

        when:
        def late = LedgerGrpc.newFutureStub(app.channel).withDeadlineAfter(200, TimeUnit.MILLISECONDS).record(named('late', bob))
        def next = app.later(named('next', bob))
        soon.eventually { assert app.waiting() == 2 }

        then:
        failureOf(late) == Status.Code.DEADLINE_EXCEEDED

        when: 'the ledger has seen the deadline too'
        Thread.sleep(200)
        row.close()

        then:
        [first, next].every { it.get(5, TimeUnit.SECONDS).answer.outcome == Outcome.OUTCOME_RECORDED }
        recorded('late') == []
        app.record(named('late', bob)).outcome == Outcome.OUTCOME_RECORDED
        balance(bob) == 98
    }

    def "an instance that stops answers all that wait first"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 1000)
        def row = lockedRow(alice)
        def first = app.later(named('first', alice))
        waitingForARow(jdbc)
        def log = new LogCapture()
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
        log.all.count { it.formattedMessage.startsWith('Recorded') } == 701
        jdbc.sql("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND database = (SELECT oid FROM pg_database WHERE datname = '$name')")
                .query(Integer).single() == 0

        cleanup:
        log?.close()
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
        def network = new SilentNetwork(PostgresServer.port)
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

    def "a writer that is stuck in the middle of a send, or that is frozen, loses the lock"() {
        given: 'a group so large that it does not fit into the buffers of the network'
        writer()
        def group = (1..20_000).collect { new LedgerRequest.Return(new ClientId(Product.TRANSFER, "a_transfer_with_a_long_name_$it"), false) }
        def network = new SilentNetwork(PostgresServer.port)
        def stuck = new TestWriter(1, url(network.server.localPort) + '&sendBufferSize=4096')
        def frozen = new TestWriter(2, url(PostgresServer.port))

        when:
        network.silentAfter = 100_000
        def save = CompletableFuture.supplyAsync({ stuck.save(group) }, { Thread.ofPlatform().daemon().start(it) })

        then: 'PostgreSQL ends both connections, although the first one still looks alive'
        new PollingConditions(timeout: 20, delay: 0.05).eventually {
            assert jdbc.sql('SELECT pg_try_advisory_xact_lock(1) AND pg_try_advisory_xact_lock(2)').query(Boolean).single()
        }
        !save.done

        cleanup:
        network?.close()
        stuck?.close()
        frozen?.close()
    }

    def "a console that hangs stops no answer, and no thread that writes a line"() {
        given:
        def app = writer()
        def alice = newAccount(USD: 100)
        def (hangs, goesOn) = [new CountDownLatch(1), new CountDownLatch(1)]
        def console = System.out
        System.out = new PrintStream(new OutputStream() {
            @Override
            void write(int one) {
                hangs.countDown()
                goesOn.await(20, TimeUnit.SECONDS)
            }
        })

        when:
        def outcomes = (1..50).collect { app.later(named("hang_$it", alice)) }.collect { it.get(5, TimeUnit.SECONDS).answer.outcome }

        then:
        outcomes.every { it == Outcome.OUTCOME_RECORDED }
        hangs.await(5, TimeUnit.SECONDS)
        balance(alice) == 50
        CompletableFuture.runAsync { LoggerFactory.getLogger(WriterSpec).warn('This thread goes on') }.get(5, TimeUnit.SECONDS) == null

        cleanup:
        System.out = console
        goesOn.countDown()
    }

    def "with one setting, each line of the log is JSON with the id of the transfer"() {
        when:
        def (failed, written) = started(url(PostgresServer.port), '--logging.structured.format.console=ecs')
        def lines = written.readLines().dropWhile { !it.startsWith('{') }.collect { JsonParserFactory.jsonParser.parseMap(it) }

        then:
        failed == null
        lines.any { it.message == 'Recorded SEND of json' && it.transfer_id == 'json' }
        lines.every { it.message && it['@timestamp'] }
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
                    'ledger:S3cret@localhost/ledger', 'ledger:S3/S3cret@localhost:1/ledger',
                    'localhost:1/ledger:S3cret@ledger', 'localhost:1/ledger%3AS3cret%40ledger', 'ledger%3AS3cret%40localhost:1/ledger',
                    'ledger:S3cret@localhost:1/ledger\n', 'localhost:1/ledger?PGHOST=ledger:S3cret@host', 'localhost:1/ledger:S3cret?@ledger']
    }

    def "the password of a URL that works is not in the log, with #settings"() {
        when:
        def (failed, log) = started(url(PostgresServer.port) + '&password=S3cret&sslpassword=S3cret', *settings)

        then:
        failed == null
        log.contains('Started')
        !log.contains('S3cret')

        where:
        settings << [[], ['--logging.level.org.springframework.jdbc=debug']]
    }

    def "a URL that changes #setting is refused at the start"() {
        when:
        new WriterConnection(new DataSourceProperties(url: url(PostgresServer.port) + "&$setting=$value"), TestWriter.TIMEOUTS)

        then:
        def refused = thrown(DatabaseUrlException)
        refused.message.contains(setting)

        where:
        setting              | value
        'readOnly'           | 'true'
        'socketTimeout'      | '0'
        'connectTimeout'     | '0'
        'sslResponseTimeout' | '0'
        'gssResponseTimeout' | '0'
        'ApplicationName'    | 'other'
        'targetServerType'   | 'any'
    }

    def "the login and the driver are settings, and no password is needed in them"() {
        given: 'a user that PostgreSQL asks for a password'
        def user = PostgresServer.USER_WITH_PASSWORD
        jdbc.sql("CREATE ROLE $user LOGIN PASSWORD 'made-at-login' IN ROLE $LedgerDatabase.APP").update()
        def address = url(PostgresServer.port).replaceFirst(/[?].*/, '')
        def login = "$address?authenticationPluginClassName=$PasswordAtLogin.name".toString()
        def (asked, opened) = [PasswordAtLogin.ASKED.get(), OtherDriver.OPENED.get()]

        when: 'nothing makes the password'
        new WriterConnection(new DataSourceProperties(url: address, username: user), TestWriter.TIMEOUTS, 1).waitForLock()

        then:
        def refused = thrown(CannotGetJdbcConnectionException)
        refused.rootCause.SQLState == '08004'

        when: 'the driver makes it'
        def lock = new WriterConnection(
                new DataSourceProperties(url: login, username: user, driverClassName: OtherDriver.name), TestWriter.TIMEOUTS, 1).waitForLock()

        then:
        lock.held
        PasswordAtLogin.ASKED.get() > asked
        OtherDriver.OPENED.get() == opened + 1

        when: 'the whole app logs in that way'
        def (failed, log) = started(login, "--spring.datasource.username=$user")

        then:
        failed == null
        !log.contains('made-at-login')

        cleanup:
        lock?.close()
        jdbc.sql("DROP ROLE $user").update()
    }

    def "a short limit for a statement in the URL does not stop the saves"() {
        when:
        def writer = new TestWriter(1, url(PostgresServer.port) + '&options=-c%20statement_timeout=1000')

        then:
        JdbcClient.create(writer.connection).sql('SHOW statement_timeout').query(String).single() == '10s'

        cleanup:
        writer?.close()
    }

    def "the app does not start with a #limit of #value"() {
        when:
        def (failed, log) = started(url(PostgresServer.port), "--ledger.writer.$limit=$value")

        then:
        Throwables.getRootCause(failed) instanceof BindValidationException

        where:
        limit               | value
        'lock-timeout'      | '0s'
        'lock-timeout'      | '5s'
        'statement-timeout' | '1s'
        'transaction-timeout' | '0s'
        'connect-timeout'   | '0s'
        'answer-timeout'    | '0s'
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

        when:
        new TestWriter(1, url(PostgresServer.port))

        then:
        thrown(CannotGetJdbcConnectionException)
    }

    private String url(int port) {
        LedgerDatabase.url(name, port)
    }

    private TestApp start(String url, Class<?>... extra) {
        def app = new TestApp(url, [], *extra)
        instances << app
        app
    }

    private TestApp start(Class<?>... extra) {
        start(url(PostgresServer.port), extra)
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

    /** What stopped the app from becoming the writer, if anything, and all that it wrote. */
    private List started(String url, String... settings) {
        // Without this, an app takes over the settings for the log of one that still runs.
        LoggingSystem.get(WriterSpec.classLoader).cleanUp()
        def (out, err) = [System.out, System.err]
        def written = new ByteArrayOutputStream()
        def both = new PrintStream(written, true)
        System.out = both
        System.err = both
        Exception stoppedBy = null
        try {
            new TestApp(url, settings.toList()).withCloseable { app ->
                waitForTheWriter(app.channel)
                app.record(named('json', newAccount(USD: 100)))
            }
        } catch (Exception failed) {
            stoppedBy = failed
        }
        try {
            // The console has a thread of its own, so all lines are there when the last one is.
            LoggerFactory.getLogger(WriterSpec).warn('The last line')
            new PollingConditions(timeout: 5).eventually { assert written.toString().contains('The last line') }
            return [stoppedBy, written.toString()]
        } finally {
            System.out = out
            System.err = err
        }
    }
}
