package com.example.ledger.apis.ledger

import com.example.ledger.LogCapture
import com.example.ledger.config.WriterProperties
import com.example.ledger.models.ledger.ClientId
import com.example.ledger.models.ledger.LedgerAnswer
import com.example.ledger.models.ledger.LedgerQuestion
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.models.ledger.Product
import com.example.transfers.config.Metrics
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.protobuf.services.HealthStatusManager
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LedgerQueueSpec extends Specification {

    static final LedgerQuestion QUESTION = new LedgerQuestion.ToRecord(new LedgerRequest.Return(new ClientId(Product.TRANSFER, 'tr_1'), false))

    def registry = new SimpleMeterRegistry()
    def queue = new LedgerQueue(new WriterProperties(500, 10_000, 10_000), new HealthStatusManager(), new LedgerMetrics(new Metrics(registry)))

    def "10,000 can wait, and the next one fails at once"() {
        given:
        queue.open()
        def waiting = (1..10_000).collect { queue.add(QUESTION) }

        expect:
        failure(queue.add(QUESTION)) == 'Too many requests wait'
        waiting.every { !it.done }
        queue.poll(Duration.ZERO).all().size() == 500
        !queue.add(QUESTION).done
    }

    def "a queue that becomes full writes one warning, until it was empty again"() {
        given:
        def log = new LogCapture()
        def small = new LedgerQueue(new WriterProperties(5, 5, 100), new HealthStatusManager(), new LedgerMetrics(new Metrics(new SimpleMeterRegistry())))
        def warnings = { log.all.count { it.formattedMessage.contains('the ledger refuses more') } }
        small.open()

        when:
        10.times { small.add(QUESTION) }

        then:
        new PollingConditions().eventually { assert warnings() == 1 }

        when:
        small.poll(Duration.ZERO)
        10.times { small.add(QUESTION) }

        then:
        new PollingConditions().eventually { assert warnings() == 2 }

        cleanup:
        log?.close()
    }

    def "the metrics say how many wait, how long they waited, and whether this instance is the writer"() {
        given:
        def value = { registry.get(it).gauge().value() }

        expect:
        value('ledger.writer.active') == 0

        when:
        queue.open()
        3.times { queue.add(QUESTION) }

        then:
        value('ledger.writer.active') == 1
        value('ledger.queue.size') == 3

        when:
        queue.poll(Duration.ZERO)
        queue.close()

        then:
        registry.get('ledger.queue.duration').timer().count() == 3
        value('ledger.queue.size') == 0
        value('ledger.writer.active') == 0
    }

    def "a queue that is not open takes nothing, and closing it fails all that wait"() {
        given:
        def early = queue.add(QUESTION)
        queue.open()
        def waiting = (1..3).collect { queue.add(QUESTION) }

        when:
        queue.close()

        then:
        ([early, queue.add(QUESTION)] + waiting).every { failure(it) == 'This instance is not the writer' }
        queue.poll(Duration.ZERO).empty
    }

    def "each call that joins while the lock is lost and won again gets one answer"() {
        given:
        def stop = new AtomicBoolean()
        def writer = CompletableFuture.runAsync {
            while (!stop.get()) {
                queue.open()
                queue.poll(Duration.ofNanos(1000)).all().each { it.answer().complete(new LedgerAnswer.Recorded()) }
                queue.close()
            }
        }

        when:
        def callers = (1..4).collect { CompletableFuture.supplyAsync { (1..20_000).collect { queue.add(QUESTION) } } }
        def answers = callers*.get().flatten() as List<CompletableFuture>
        stop.set(true)
        writer.get()

        then: 'none is left behind'
        answers.every { it.done }
        answers.any { !it.completedExceptionally }
    }

    def "none is left behind when the queue closes while calls join, and stays closed"() {
        given:
        def callers = Executors.newFixedThreadPool(3)

        expect:
        (1..3000).every {
            queue.open()
            def start = new CyclicBarrier(4)
            def joined = (1..3).collect { callers.submit({ start.await(); (1..100).collect { queue.add(QUESTION) } } as Callable) }
            start.await()
            queue.close()
            joined.every { it.get().every { it.done } }
        }

        cleanup:
        callers.shutdownNow()
    }

    private static String failure(CompletableFuture<LedgerAnswer> answer) {
        try {
            answer.get(1, TimeUnit.SECONDS)
            return null
        } catch (ExecutionException failed) {
            def status = (failed.cause as StatusRuntimeException).status
            assert status.code == Status.Code.UNAVAILABLE
            return status.description
        }
    }
}
