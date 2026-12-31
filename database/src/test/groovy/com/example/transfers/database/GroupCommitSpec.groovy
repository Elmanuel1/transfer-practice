package com.example.transfers.database

import spock.lang.Specification
import spock.lang.Timeout
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

@Timeout(10)
class GroupCommitSpec extends Specification {

    def batches = new CopyOnWriteArrayList<List<Integer>>()
    def commits = new Semaphore(0)

    def "values that come while a transaction is open are saved together in the next ones, and each gets its own result"() {
        given:
        def group = new GroupCommit<Integer, String>(3, { batch -> batches << batch; commits.acquire(); batch.collect { "saved $it".toString() } })
        def first = saveLater(group, 0)
        new PollingConditions(timeout: 5).eventually { assert batches == [[0]] }

        when:
        def others = (1..5).collect { saveLater(group, it) }
        new PollingConditions(timeout: 5).eventually { assert group.waiting.size() == 5 }
        commits.release(3)

        then:
        ([first] + others)*.join() == (0..5).collect { "saved $it".toString() }
        batches*.size() == [1, 3, 2]
        batches.flatten().toSet() == (0..5).toSet()
    }

    def "a transaction that fails fails for all that are in it, and the next one is made"() {
        given:
        def group = new GroupCommit<Integer, Integer>(50, { batch ->
            batches << batch
            commits.acquire()
            if (batch.size() == 3) {
                throw failure
            }
            batch
        })
        def first = saveLater(group, 0)
        new PollingConditions(timeout: 5).eventually { assert batches == [[0]] }

        when:
        def others = (1..3).collect { saveLater(group, it) }
        new PollingConditions(timeout: 5).eventually { assert group.waiting.size() == 3 }
        commits.release(3)

        then:
        first.join() == 0
        others.every { causeOf(it).is(failure) }
        group.save(4) == 4

        where:
        failure << [new IllegalStateException('the database is down'), new StackOverflowError()]
    }

    private static Throwable causeOf(CompletableFuture<?> failed) {
        try {
            failed.get(5, TimeUnit.SECONDS)
            null
        } catch (ExecutionException thrown) {
            thrown.cause
        }
    }

    private static CompletableFuture<?> saveLater(GroupCommit group, int value) {
        CompletableFuture.supplyAsync({ group.save(value) }, { Thread.startVirtualThread(it) })
    }
}
