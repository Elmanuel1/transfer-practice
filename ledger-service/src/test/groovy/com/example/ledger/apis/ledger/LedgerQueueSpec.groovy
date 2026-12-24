package com.example.ledger.apis.ledger

import com.example.ledger.models.ledger.ClientId
import com.example.ledger.models.ledger.LedgerAnswer
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.models.ledger.Product
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.protobuf.services.HealthStatusManager
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LedgerQueueSpec extends Specification {

    static final LedgerRequest REQUEST = new LedgerRequest.Return(new ClientId(Product.TRANSFER, 'tr_1'), false)

    def queue = new LedgerQueue(new HealthStatusManager())

    def "10,000 can wait, and the next one fails at once"() {
        given:
        queue.open()
        def waiting = (1..10_000).collect { queue.add(REQUEST) }

        expect:
        failure(queue.add(REQUEST)) == 'Too many requests wait'
        waiting.every { !it.done }
        queue.takeGroup(Duration.ZERO).all().size() == 500
        !queue.add(REQUEST).done
    }

    def "a queue that is not open takes nothing, and closing it fails all that wait"() {
        given:
        def early = queue.add(REQUEST)
        def open = queue.open()
        def waiting = (1..3).collect { queue.add(REQUEST) }

        when:
        open.close()

        then:
        ([early, queue.add(REQUEST)] + waiting).every { failure(it) == 'This copy is not the writer' }
        queue.takeGroup(Duration.ZERO).empty
    }

    def "each call that joins while the lock is lost and won again gets one answer"() {
        given:
        def stop = new AtomicBoolean()
        def writer = CompletableFuture.runAsync {
            while (!stop.get()) {
                def open = queue.open()
                queue.takeGroup(Duration.ofNanos(1000)).all().each { it.answer().complete(new LedgerAnswer.Recorded()) }
                open.close()
            }
        }

        when:
        def callers = (1..4).collect { CompletableFuture.supplyAsync { (1..20_000).collect { queue.add(REQUEST) } } }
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
            def open = queue.open()
            def start = new CyclicBarrier(4)
            def joined = (1..3).collect { callers.submit({ start.await(); (1..100).collect { queue.add(REQUEST) } } as Callable) }
            start.await()
            open.close()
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
