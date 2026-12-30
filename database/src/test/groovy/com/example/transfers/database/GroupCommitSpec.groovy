package com.example.transfers.database

import spock.lang.Specification
import spock.lang.Timeout
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore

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
            if (batch == [1]) {
                throw failure
            }
            batch
        })

        when:
        group.save(1)

        then:
        def failed = thrown(CompletionException)
        failed.cause.is(failure)

        and:
        group.save(2) == 2

        where:
        failure << [new IllegalStateException('the database is down'), new StackOverflowError()]
    }

    private static CompletableFuture<?> saveLater(GroupCommit group, int value) {
        CompletableFuture.supplyAsync({ group.save(value) }, { Thread.startVirtualThread(it) })
    }
}
