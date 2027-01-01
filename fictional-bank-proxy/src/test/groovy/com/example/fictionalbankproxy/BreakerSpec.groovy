package com.example.fictionalbankproxy

import com.example.bankproxy.BankDatabase
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.search.RequiredSearch
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import spock.lang.AutoCleanup
import spock.lang.Shared

// A bank that is down for all payments. The breaker has the settings of production, except that it tests the bank sooner.
class BreakerSpec extends FictionalBankSpecification {

    static final int CALLS = 20

    @Shared
    @AutoCleanup
    ProxyApp app = new ProxyApp(bank.url(), ['bank-proxy.breaker.calls': CALLS, 'bank-proxy.breaker.open-for': '3s'])

    def "while the bank is down, a payment is not sent, and after 10 minutes it is cancelled once the bank says that it does not have it"() {
        given: "a bank that answers no send, and no status request"
        def others = (1..CALLS).collect { UUID.randomUUID().toString() }
        def older = (1..2).collect { UUID.randomUUID().toString() }
        def atTheBank = UUID.randomUUID().toString()
        bank.payments[atTheBank] = [paymentId: atTheBank, status: 'PDNG']
        bank.isDown = true
        others.each { app.calls.send(payment(it)) }
        soon.eventually { assert warnings().any { it.startsWith('This app stops calling the bank') } }

        when:
        app.calls.send(payment(id))
        timePasses('9 minutes')
        [[older[0]], [older[1], atTheBank]].each { stopped ->
            stopped.each { app.calls.send(payment(it)) }
            stopped.each { timePasses('10 minutes', it) }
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

    def "a payment that another instance is about to send is not stopped"() {
        given: "a bank that this instance does not call"
        bank.isDown = true
        def others = (1..CALLS).collect { UUID.randomUUID().toString() }
        others.each { app.calls.send(payment(it)) }
        soon.eventually { assert app.context.getBean(MeterRegistry).get('bank.breaker.open').gauge().value() == 1 }
        saveUnsent()
        def other = BankDatabase.dataSource().connection
        other.autoCommit = false
        def instance = JdbcClient.create(new SingleConnectionDataSource(other, true))

        when: "the other instance picks a payment that has waited too long, just before this one can"
        jdbc.sql("UPDATE payments SET next_call_at = now() - INTERVAL '11 minutes', claimed_until = now() + INTERVAL '0.5 seconds' WHERE id = ?")
                .param(id).update()
        instance.sql('SELECT id FROM payments WHERE id = ? FOR NO KEY UPDATE').param(id).query(String).single()
        sleep(1000)

        and: "saves that it sends it"
        instance.sql("""
                UPDATE payments SET status = 'IN_PROGRESS', sends = 1, first_sent_at = now(), last_sent_at = now(), next_call = 'FIND_STATUS',
                    next_call_at = now() + INTERVAL '187 seconds', claimed_until = now() + INTERVAL '1 minute' WHERE id = ?""").param(id).update()
        other.commit()
        sleep(300)

        then:
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 1]
        jdbc.sql('SELECT count(*) FROM cancellation_requests WHERE payment_id = ?').param(id).query(Integer).single() == 0

        cleanup:
        other?.close()
        bank.isDown = false
        [id, *others].each { timePasses(NOT_FOUND_COUNTS_AFTER, it) }
        soon.eventually { assert [id, *others].every { row(it).status == 'PAID' } }
    }

    def "a repeat that waits while the bank is down is not cancelled, and the bank is asked again before it is sent"() {
        given:
        bank.isDown = true
        def others = (1..CALLS).collect { UUID.randomUUID().toString() }
        others.each { app.calls.send(payment(it)) }
        soon.eventually { assert app.context.getBean(MeterRegistry).get('bank.breaker.open').gauge().value() == 1 }

        when:
        saveRepeat('11 minutes')

        then:
        soon.eventually { assert row().next_call == 'FIND_STATUS' }
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 1]
        jdbc.sql('SELECT count(*) FROM cancellation_requests WHERE payment_id = ?').param(id).query(Integer).single() == 0

        when:
        bank.isDown = false
        others.each { timePasses(NOT_FOUND_COUNTS_AFTER, it) }

        then:
        soon.eventually { assert [id, *others].every { row(it).status == 'PAID' } }
        bank.requests.findAll { it.paymentId == id }*.method.with { it.indexOf('GET') < it.indexOf('POST') }
        bank.taken.count { it == id } == 1
    }

    private RequiredSearch metric(String name, String... tags) {
        app.context.getBean(MeterRegistry).get(name).tags(tags)
    }

    private List<String> warnings() {
        new ArrayList<>(log.list)*.formattedMessage
    }
}
