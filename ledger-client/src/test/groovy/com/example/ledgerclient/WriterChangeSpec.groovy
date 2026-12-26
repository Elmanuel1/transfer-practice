package com.example.ledgerclient

import com.example.ledger.SilentNetwork
import com.example.ledgerclient.models.ledger.LedgerAnswer
import com.example.ledgerclient.models.ledger.LedgerRequest
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

class WriterChangeSpec extends Specification {

    static final LedgerRequest BACK = new LedgerRequest.Return(false)

    @AutoCleanup
    FakeLedger first = new FakeLedger(true)
    @AutoCleanup
    FakeLedger second = new FakeLedger(false)

    def "calls go only to the instance that writes, and follow it within 2 seconds"() {
        given:
        def ledger = TestCaller.of([first.port, second.port])
        answeredBy(first, ledger, 10)

        when: "the first one stops writing before the second one starts, as when the lock changes hands"
        first.writes(false)
        second.writes(true)

        then:
        answeredBy(second, ledger, 2)

        cleanup:
        ledger.close()
    }

    def "a writer whose machine is gone is given up after about 12 seconds, though its connection stays open"() {
        given:
        def network = new SilentNetwork(first.port)
        def ledger = TestCaller.of([network.server.localPort, second.port])
        answeredBy(first, ledger, 10)

        when:
        network.silent = true
        second.writes(true)

        then:
        answeredBy(second, ledger, 16)

        cleanup:
        ledger.close()
        network.close()
    }

    // Several in a row: with two instances in turn, one lost call in two would still look fine now and then.
    private static void answeredBy(FakeLedger instance, TestCaller ledger, int seconds) {
        new PollingConditions(timeout: seconds, delay: 0.05).eventually {
            def before = instance.received.size()
            assert (1..6).every { ledger.record('tr_1', BACK) == new LedgerAnswer.Recorded() }
            assert instance.received.size() == before + 6
        }
    }
}
