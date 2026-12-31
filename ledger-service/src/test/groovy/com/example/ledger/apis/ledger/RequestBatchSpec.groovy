package com.example.ledger.apis.ledger

import com.example.ledger.LedgerSpecification
import com.example.ledger.TestWriter
import com.example.ledger.exception.WriterLockLostException
import com.example.ledger.models.ledger.*
import com.example.ledger.services.ledger.LedgerService
import com.example.transfers.config.Metrics
import com.example.transfers.models.currency.Currency
import io.grpc.Context
import io.grpc.Status
import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.grpc.StatusRuntimeException
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** Bad requests among good ones, in batches that are chosen here. */
class RequestBatchSpec extends LedgerSpecification {

    static final LedgerResult RECORDED = new LedgerResult.Recorded()

    /** An amount on which the ledger fails, as no request over the network can have. */
    static class BadAmount extends BigDecimal {
        final Error error

        BadAmount(Error error) {
            super(0)
            this.error = error
        }

        @Override
        int signum() {
            throw error
        }
    }

    def writer = new TestWriter(100 + NEXT.incrementAndGet())
    def realLedger = writer.context.getBean(LedgerService)
    int saves = 0
    def registry = new SimpleMeterRegistry()
    def metrics = new LedgerMetrics(new Metrics(registry))
    LedgerService counted = { lock, commands -> saves++; realLedger.processAll(lock, commands) }

    def cleanup() {
        writer.close()
        booksAreRight()
    }

    def "a request that the database always refuses fails alone, and the others are recorded once"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def bad = "bad_$transfer".toString()
        jdbc.sql("ALTER TABLE ledger_transactions ADD CONSTRAINT $bad CHECK (client_id <> '$bad') NOT VALID".toString()).update()
        def batch = batch(pay('first', alice, bob), pay(bad, alice, bob), pay('last', alice, bob))

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        answer(batch, 0) == RECORDED
        answer(batch, 1) == Status.Code.UNAVAILABLE
        answer(batch, 2) == RECORDED
        saves == 1 + 3
        failures() == [save_failed: 1]
        timedSaves() == [refused_by_check: 2, saved: 2]
        registry.get('ledger.batch.size').summary().with { [count(), totalAmount()] } == [1, 3]
        balance(alice) == 98
        writer.lock.held

        cleanup:
        jdbc.sql("ALTER TABLE ledger_transactions DROP CONSTRAINT IF EXISTS $bad".toString()).update()
    }

    def "when a batch fails for a moment, its requests are recorded one at a time"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def batch = batch(pay('first', alice, bob), pay('last', alice, bob))
        def failsOnce = { lock, commands ->
            saves++
            if (saves == 1) {
                throw new IllegalStateException('on purpose')
            }
            realLedger.processAll(lock, commands)
        } as LedgerService

        when:
        batch.save(failsOnce, writer.lock, metrics)

        then:
        [0, 1].every { answer(batch, it) == RECORDED }
        saves == 1 + 2
        failures() == [save_failed: 1]
        timedSaves() == [failed: 1, saved: 2]
    }

    def "a batch whose balance was changed by hand is counted, and its requests are recorded one at a time"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        batch(pay('before', alice, bob)).save(counted, writer.lock, metrics)
        jdbc.sql("UPDATE balances SET balance = balance + 5 WHERE account_id = '$alice'".toString()).update()

        when:
        batch(pay('first', alice, bob), pay('last', alice, bob)).save(counted, writer.lock, metrics)

        then:
        failures() == [balance_changed: 1]
        timedSaves() == [saved: 3, refused_by_check: 1]

        cleanup:
        jdbc.sql("UPDATE balances SET balance = balance - 5 WHERE account_id = '$alice'".toString()).update()
    }

    def "a request that uses up the stack gets an error, and the others are recorded"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def batch = batch(pay('first', alice, bob), pay('bad', alice, bob, new BadAmount(new StackOverflowError())), pay('last', alice, bob))

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        answer(batch, 0) == RECORDED
        AnswerMapper.toAnswer(answer(batch, 1) as LedgerResult).outcome.name() == 'OUTCOME_ERROR'
        answer(batch, 2) == RECORDED
        balance(alice) == 98
        failures() == [request_failed: 1]
    }

    def "a request that uses up the memory gets an error, nothing is saved, and the writer stops"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def batch = batch(pay('first', alice, bob), pay('bad', alice, bob, new BadAmount(new OutOfMemoryError('on purpose'))), pay('last', alice, bob))

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        thrown(OutOfMemoryError)
        answer(batch, 0) == Status.Code.UNAVAILABLE
        answer(batch, 1) instanceof LedgerResult.WrongRequest
        answer(batch, 2) == Status.Code.UNAVAILABLE
        saves == 1
        failures() == [java_error: 1]
        balance(alice) == 100
    }

    def "a repeat that the ledger fails on gets no answer when the first one was #answered, and the next repeat gets that answer"() {
        given:
        def (alice, bob) = [newAccount(USD: dollars), newAccount(USD: 0)]
        def first = batch(pay('first', alice, bob))
        def failing = batch(pay('first', alice, bob, new BadAmount(new StackOverflowError())))
        def next = batch(pay('first', alice, bob))

        when:
        first.save(counted, writer.lock, metrics)
        failing.save(counted, writer.lock, metrics)

        then: 'the writer starts again'
        thrown(StackOverflowError)
        answer(failing, 0) == Status.Code.UNAVAILABLE
        failures() == [java_error: 1]

        when:
        next.save(counted, writer.lock, metrics)

        then:
        answer(next, 0) == answer(first, 0)
        answered.isInstance(answer(next, 0))
        balance(alice) == 0

        where:
        dollars | answered
        1       | LedgerResult.Recorded
        0       | LedgerResult.Refused
    }

    def "in one batch, #order: the first of them decides"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def request = pay('first', alice, bob)
        def batch = asking(commands(request))

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        (0..1).collect { answer(batch, it) } == [expected] * 2
        balance(alice) == left
        refusals("${transfer}_first") == refused
        saves == 1

        where:
        order                   | commands                                                                | expected                                       | left | refused
        'a payment, then close' | { [new LedgerCommand.Record(it), new LedgerCommand.Confirm(it, true)] } | RECORDED                                       | 99   | 0
        'close, then a payment' | { [new LedgerCommand.Confirm(it, true), new LedgerCommand.Record(it)] } | new LedgerResult.Refused(RefusalReason.CLOSED) | 100  | 1
        'close twice'           | { [new LedgerCommand.Confirm(it, true)] * 2 }                           | new LedgerResult.Refused(RefusalReason.CLOSED) | 100  | 1
    }

    def "to confirm a missing request does not work it out, so one that would use up the memory harms nobody"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def bad = pay('bad', alice, bob, new BadAmount(new OutOfMemoryError('on purpose')))
        def batch = asking([new LedgerCommand.Confirm(bad, false), new LedgerCommand.Confirm(bad, true)])

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        [answer(batch, 0), answer(batch, 1)] == [new LedgerResult.Missing(), new LedgerResult.Refused(RefusalReason.CLOSED)]
        failures() == [:]
    }

    def "to confirm a recorded request can use up the stack: it alone has no answer, and the other 99 have theirs"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        batch(pay('bad', alice, bob)).save(counted, writer.lock, metrics)
        def bad = pay('bad', alice, bob, new BadAmount(new StackOverflowError()))
        def batch = asking((0..99).collect { new LedgerCommand.Confirm(it == 50 ? bad : pay("other_$it", alice, bob), false) })

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        (0..99).every { it == 50 ? answer(batch, it) instanceof LedgerResult.Unanswered : answer(batch, it) == new LedgerResult.Missing() }
        failures() == [:]
        writer.lock.held
    }

    def "to confirm a recorded request can use up the memory: nobody hears that it is wrong, and the writer stops"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        batch(pay('bad', alice, bob)).save(counted, writer.lock, metrics)
        def batch = asking([new LedgerCommand.Confirm(pay('bad', alice, bob, new BadAmount(new OutOfMemoryError('on purpose'))), false)])

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        thrown(OutOfMemoryError)
        answer(batch, 0) == Status.Code.UNAVAILABLE
        failures() == [java_error: 1]
    }

    def "nothing is tried again when the connection is lost"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def batch = batch(pay('first', alice, bob), pay('last', alice, bob))
        def process = JdbcClient.create(writer.connection).sql('SELECT pg_backend_pid()').query(Integer).single()
        jdbc.sql("SELECT pg_terminate_backend($process, 5000)".toString()).query(Boolean).single()

        when:
        batch.save(counted, writer.lock, metrics)

        then: 'the writer connects again'
        thrown(DataAccessException)
        failures() == [connection_lost: 1]
        [0, 1].every { answer(batch, it) == Status.Code.UNAVAILABLE }
        saves == 1
        balance(alice) == 100
    }

    def "nothing is tried again when another instance has the lock"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def batch = batch(pay('first', alice, bob), pay('last', alice, bob))
        JdbcClient.create(writer.connection).sql("SELECT pg_advisory_unlock($writer.number)".toString()).query(Boolean).single()
        def other = dataSource.connection
        other.createStatement().execute("SELECT pg_advisory_lock($writer.number)".toString())

        when:
        batch.save(counted, writer.lock, metrics)

        then: 'the writer connects again'
        thrown(WriterLockLostException)
        failures() == [lock_lost: 1]
        [0, 1].every { answer(batch, it) == Status.Code.UNAVAILABLE }
        saves == 1
        balance(alice) == 100

        cleanup:
        other?.close()
    }

    def "a batch whose callers have all gone is not saved"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def call = Context.ROOT.withCancellation()
        def batch = new RequestBatch([new PendingRequest(new LedgerCommand.Record(pay('gone', alice, bob)), new CompletableFuture<LedgerResult>(), call, Timer.start())])
        call.cancel(null)

        when:
        batch.save(counted, writer.lock, metrics)

        then:
        saves == 0
        registry.get('ledger.batch.size').summary().count() == 0
        batch.all()[0].result().done
    }

    /** The reasons of the batches that failed, with how often. */
    private Map<String, Integer> failures() {
        registry.find('ledger.batch.failures').counters().findAll { it.count() > 0 }.collectEntries { [it.id.getTag('reason'), it.count() as int] }
    }

    /** The results of the saves, with how often. */
    private Map<String, Integer> timedSaves() {
        registry.find('ledger.save.duration').timers().findAll { it.count() > 0 }.collectEntries { [it.id.getTag('result'), it.count() as int] }
    }

    private static RequestBatch batch(LedgerRequest... requests) {
        asking(requests.collect { new LedgerCommand.Record(it) })
    }

    private static RequestBatch asking(List<LedgerCommand> commands) {
        new RequestBatch(commands.collect { new PendingRequest(it, new CompletableFuture<LedgerResult>(), Context.ROOT, Timer.start()) })
    }

    private LedgerRequest pay(String name, String sender, String receiver, BigDecimal fee = 0.0) {
        def dollar = new Amount(1.0, Currency.USD)
        def id = name.endsWith(transfer) ? name : "${transfer}_$name"
        new LedgerRequest.Pay(new ClientId(Product.TRANSFER, id), new SentMoney(sender, dollar, fee), receiver, dollar)
    }

    /** The answer, or the status of the failed call. */
    private static Object answer(RequestBatch batch, int index) {
        try {
            return batch.all()[index].result().get(0, TimeUnit.SECONDS)
        } catch (ExecutionException failed) {
            return (failed.cause as StatusRuntimeException).status.code
        }
    }
}
