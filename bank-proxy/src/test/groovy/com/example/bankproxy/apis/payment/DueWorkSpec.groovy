package com.example.bankproxy.apis.payment

import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.function.Consumer
import java.util.function.IntFunction

class DueWorkSpec extends Specification {

    def soon = new PollingConditions(timeout: 5, delay: 0.01)
    def limits = new CopyOnWriteArrayList<Integer>()
    def answers = new Semaphore(0)
    @AutoCleanup('pickNoMore')
    def work

    def "it takes no more than calls are free, and each call that ends makes place for one more"() {
        given: "more work than it can do, and calls that last until the test lets one end"
        work = new DueWork<Integer>('sends', 5, 3, { int limit -> limits << limit; (1..limit).toList() } as IntFunction, { answers.acquire() } as Consumer)

        when:
        3.times { work.start() }

        then:
        soon.eventually { assert limits.sum() == 5 }
        limits == [3, 2]

        when:
        answers.release()

        then:
        soon.eventually { assert limits == [3, 2, 1] }

        cleanup:
        work.pickNoMore()
        answers.release(1000)
    }

    def "work that fails, and a look for work that fails, both give their places back"() {
        given:
        def looks = [{ throw new IllegalStateException('the database is down') }, { ['fails', 'fails too'] }, *[{ [] }] * 9].iterator()
        work = new DueWork<String>('sends', 2, 50, { int limit -> limits << limit; looks.next()() } as IntFunction,
                { throw new IllegalStateException(it) } as Consumer)

        when:
        work.start()
        soon.eventually { assert limits == [2] }
        soon.eventually { assert work.freeCalls.availablePermits() == 2 }
        work.start()

        then:
        soon.eventually { assert limits.size() >= 3 && work.freeCalls.availablePermits() == 2 }
        limits.take(2) == [2, 2]
    }

    def "a thread that was about to look for work takes none once the app stops"() {
        given:
        IntFunction<List<String>> pick = Mock()
        work = new DueWork<String>('sends', 1, 50, pick, Stub(Consumer))

        when:
        work.pickNoMore()
        work.run()

        then:
        0 * pick.apply(_)
    }
}
