package com.example.fictionalbankproxy

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.search.RequiredSearch
import spock.lang.AutoCleanup
import spock.lang.Shared

// A bank that is down for all payments. The breaker has the settings of production, except that it tests the bank sooner.
class BreakerSpec extends FictionalBankSpecification {

    static final int CALLS = 20

    @Shared
    @AutoCleanup
    ProxyApp app = new ProxyApp(bank.url(), ['bank-proxy.breaker.calls': CALLS, 'bank-proxy.breaker.open-for': '1s'])

    def "while the bank is down, a payment is not sent, and after 5 minutes it is cancelled once the bank says that it does not have it"() {
        given: "a bank that answers no send, and no question"
        def others = (1..CALLS).collect { UUID.randomUUID().toString() }
        def older = (1..2).collect { UUID.randomUUID().toString() }
        def atTheBank = UUID.randomUUID().toString()
        bank.payments[atTheBank] = [paymentId: atTheBank, status: 'PDNG']
        bank.isDown = true
        others.each { app.calls.send(payment(it)) }
        soon.eventually { assert warnings().any { it.startsWith('This app stops calling the bank') } }

        when:
        app.calls.send(payment(id))
        timePasses('4 minutes')
        [[older[0]], [older[1], atTheBank]].each { stopped ->
            stopped.each { app.calls.send(payment(it)) }
            stopped.each { timePasses('5 minutes', it) }
            soon.eventually { assert stopped.every { row(it).next_call == 'FIND_STATUS' } }
        }

        then: "others were stopped twice since then, but it still waits, and no send is saved"
        row().subMap('status', 'sends', 'next_call') == [status: 'PENDING', sends: 0, next_call: 'SEND']

        when:
        timePasses('1 minute')

        then:
        soon.eventually { assert row().next_call == 'FIND_STATUS' }
        row().subMap('status', 'sends') == [status: 'PENDING', sends: 0]
        metric('bank.breaker.open').gauge().value() == 1
        metric('bank.payments.oldest.age').meter().measure().first().value > 0
        metric('bank.calls', 'result', 'no_answer', 'call', 'send').timer().count() >= CALLS / 2
        jdbc.sql('SELECT requested_by FROM cancellation_requests WHERE payment_id = ?').param(id).query(String).single() == 'BANK_UNAVAILABLE'

        when:
        bank.isDown = false
        [id, *older, atTheBank, *others].each { timePasses(NOT_FOUND_COUNTS_AFTER, it) }

        then:
        soon.eventually {
            assert [id, *older].every {
                row(it).subMap('status', 'cancelled_by', 'sends') == [status: 'CANCELLED', cancelled_by: 'BANK_UNAVAILABLE', sends: 0]
            }
        }
        [id, *older].every { bank.sends(it).empty }
        soon.eventually { assert others.every { row(it).status == 'PAID' } }
        bank.taken.countBy { it }.every { it.value == 1 }

        and: "the bank has one that we never sent, so no money goes back, and a person is told"
        soon.eventually { assert row(atTheBank).subMap('status', 'cancelled_by') == [status: 'IN_PROGRESS', cancelled_by: null] }
        bank.sends(atTheBank).empty
        errors() == ["Payment $atTheBank is at the bank, and was never sent".toString()]

        and:
        metric('bank.payments.results', 'status', 'CANCELLED', 'cancelled_by', 'BANK_UNAVAILABLE').counter().count() == 3
        metric('bank.payments.results', 'status', 'PAID').counter().count() == CALLS
        metric('bank.sends', 'number', '1').counter().count() + metric('bank.sends', 'number', '2').counter().count() >= CALLS

        when: "the bank pays it"
        bank.payments[atTheBank] = [paymentId: atTheBank, status: 'ACSC']
        timePasses('5 minutes', atTheBank)

        then:
        soon.eventually { assert row(atTheBank).status == 'PAID' }
    }

    private RequiredSearch metric(String name, String... tags) {
        app.context.getBean(MeterRegistry).get(name).tags(tags)
    }

    private List<String> warnings() {
        new ArrayList<>(log.list)*.formattedMessage
    }
}
