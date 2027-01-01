package com.example.fictionalbankproxy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import org.slf4j.LoggerFactory
import spock.lang.AutoCleanup
import spock.lang.Shared

import java.util.concurrent.CountDownLatch

import static com.example.fictionalbank.FictionalBank.after
import static com.example.fictionalbank.FictionalBank.cutsTheConnection
import static com.example.fictionalbank.FictionalBank.neverFinishesItsAnswer
import static com.example.fictionalbank.FictionalBank.notFound
import static com.example.fictionalbank.FictionalBank.says
import static com.example.fictionalbank.FictionalBank.takes

// Where nothing must happen, a test waits for 0.3 seconds: 6 times as long as the app waits before it looks for work.
class SendToBankSpec extends FictionalBankSpecification {

    @Shared
    @AutoCleanup
    ProxyApp app = new ProxyApp(bank.url())

    def "a payment goes to the bank after its send is saved, and is paid"() {
        given:
        def bankHasIt = new CountDownLatch(1)
        bank.onSend(id, after(bankHasIt, takes('ACSC')))

        when:
        send()
        soon.eventually { assert bank.sends(id).size() == 1 }

        then: "the send is saved while the bank still works on it, with 60 seconds for this instance"
        def saved = row()
        saved.subMap('status', 'sends', 'next_call') == [status: 'IN_PROGRESS', sends: 1, next_call: 'FIND_STATUS']
        saved.first_sent_at == saved.last_sent_at
        saved.next_call_at.time - saved.last_sent_at.time == 187_000
        saved.claimed_until.time - saved.last_sent_at.time == 60_000

        when:
        bankHasIt.countDown()

        then:
        settled(1, 0)
        row().subMap('status', 'reason_code', 'next_call', 'next_call_at') ==
                [status: 'PAID', reason_code: null, next_call: null, next_call_at: null]
        bank.sends(id).first().body == [
                paymentId: id, amount: '10.50', currency: 'USD', message: 'Rent of May',
                sender   : [name: 'Alice Sender', street: '1 Main Street', postcode: '100001', town: 'Lagos', country: 'NG'],
                receiver : [name: 'Bob Receiver', bank: 'ABCDUS33', accountNumber: '0123456789']]
    }

    def "when the bank #what, the payment is not sent again, and the status decides"() {
        given:
        bank.onSend(id, answer)

        when:
        send()

        then:
        settled(1, 0)
        row().status == 'IN_PROGRESS'

        when: "nothing happens before 3 minutes after the last moment of the send"
        timePasses('3 minutes')
        sleep(300)

        then:
        settled(1, 0)

        when:
        bank.payments[id] = [paymentId: id, status: 'ACSC']
        timePasses('7 seconds')

        then:
        settled(1, 1)
        row().status == 'PAID'
        bank.taken.count { it == id } <= 1
        errors().size() == logged

        where:
        what                                  | answer                                       | logged
        'cuts the connection'                 | cutsTheConnection()                          | 0
        'never finishes its answer'           | neverFinishesItsAnswer()                     | 0
        'fails'                               | says(500, [status: 'RJCT'])                  | 0
        'says no more than an error page'     | says(502, '<html>Bad gateway</html>')        | 0
        'answers with something else'         | says(200, 'null')                            | 0
        'answers without a status'            | says(200, [reasonCode: 'AC04'])              | 0
        'is still working on it'              | takes('PDNG')                                | 0
        'has a code that nobody knows'        | takes('WHAT\n')                              | 1
        'answers about another payment'       | says(200, [paymentId: 'x', status: 'RJCT'])  | 1
    }

    def "a payment that failed is asked for at once, and is saved as failed when the status says so too"() {
        given:
        bank.onSend(id, takes('RJCT', 'AC04'))

        when:
        send()

        then:
        settled(1, 1)
        row().subMap('status', 'reason_code') == [status: 'FAILED', reason_code: 'AC04']
    }

    def "a payment that failed in the answer but is #then in the status is #saved"() {
        given:
        bank.onSend(id, says(200, [status: 'RJCT', reasonCode: 'AC04']))
        bank.onStatus(id, says(200, [status: then]))

        when:
        send()

        then:
        settled(1, 1)
        row().subMap('status', 'reason_code') == [status: saved, reason_code: null]

        where:
        then   | saved
        'ACSC' | 'PAID'
        'PDNG' | 'IN_PROGRESS'
    }

    def "'not found' counts only 3 minutes after a send, and there are 3 sends at most"() {
        given: "a bank that loses every payment, and says so at once"
        bank.onSend(id, *([says(200, [status: 'RJCT'])] * 3))

        when:
        send()

        then: "it is asked at once, and again after 3 minutes"
        settled(1, 1)
        row().status == 'IN_PROGRESS'
        nextCheckIsIn(177_000, 187_000)

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(2, 3)
        row().sends == 2

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(3, 5)
        row().sends == 3

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then: "no fourth one. The bank never had it, and says so to a cancellation request too"
        settled(3, 7)
        bank.cancellations(id)*.body.reasonCode == ['TECH']
        row().subMap('status', 'sends', 'cancelled_by') == [status: 'CANCELLED', sends: 3, cancelled_by: 'NOT_FOUND']
        bank.sends(id)*.paymentId == [id] * 3
    }

    def "after a second send, 'failed' counts only 3 minutes after it"() {
        given:
        bank.onSend(id, cutsTheConnection(false), takes('RJCT', 'AC04'))

        when:
        send()
        settled(1, 0)
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then: "not found, sent again, failed, and asked at once"
        settled(2, 2)
        row().status == 'IN_PROGRESS'

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(2, 3)
        row().subMap('status', 'reason_code') == [status: 'FAILED', reason_code: 'AC04']
    }

    def "the bank is asked every 5 minutes, and a person is told after 30 minutes and after 12 hours"() {
        given:
        bank.onSend(id, takes('PDNG'))
        send()
        settled(1, 0)

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)
        settled(1, 1)

        then:
        nextCheckIsIn(290_000, 300_000)

        when: "the time of each check, in minutes after the send"
        def told = [8: '5 minutes', 33: '25 minutes', 38: '5 minutes', 723: '685 minutes', 728: '5 minutes'].entrySet().withIndex().findAll { check, i ->
            def before = errors().size()
            timePasses(check.value)
            settled(1, i + 2)
            errors().size() > before
        }*.v1*.key

        then:
        told == [33, 723]
        errors().every { it.startsWith("Payment $id has no result since ") }

        when: "the bank answers after all"
        bank.payments[id] = [paymentId: id, status: 'ACSC']
        timePasses('5 minutes')

        then:
        settled(1, 7)
        row().status == 'PAID'
        errors().size() == 2
    }

    def "a payment that failed for the reason '#reason' is saved without a reason, and a person is told"() {
        given:
        bank.onSend(id, takes('RJCT', reason))

        when:
        send()

        then:
        settled(1, 1)
        row().subMap('status', 'reason_code') == [status: 'FAILED', reason_code: null]
        errors() == ["The bank gave the unknown reason $printed for payment $id, so it is saved without one".toString()]

        where:
        reason               | printed
        'INSUFFICIENT_FUNDS' | 'INSUFFICIENT_FUNDS'
        'no\n'               | 'no?'
        ''                   | ''
    }

    def "an answer that says nothing about the payment is a warning with its HTTP status, such as #code"() {
        given:
        bank.onSend(id, says(code, body))

        when:
        send()

        then:
        settled(1, 0)
        ProxyApp.awaitIdle()
        log.list.findAll { it.level == Level.WARN }*.formattedMessage ==
                ["The bank answered with HTTP status $code about payment $id, and not what became of it".toString()]

        where:
        code | body
        401  | 'wrong signature'
        500  | [status: 'RJCT']
        200  | 'null'
    }

    def "the full error of a response that cannot be read is in the log with DEBUG"() {
        given:
        def mapperLog = LoggerFactory.getLogger('com.example.fictionalbankproxy.clients.FictionalBankMapper') as Logger
        mapperLog.level = Level.DEBUG
        bank.onSend(id, says(502, 'hello'))

        when:
        send()
        settled(1, 0)
        ProxyApp.awaitIdle()

        then:
        def logged = log.list.find { it.formattedMessage == 'A response of the bank cannot be read' }
        logged.level == Level.DEBUG
        ThrowableProxyUtil.asString(logged.throwableProxy).contains("Unrecognized token 'hello'")

        cleanup:
        mapperLog.level = null
    }

    def "'not found' that comes after another instance took the payment sends nothing"() {
        given:
        def late = new CountDownLatch(1)
        bank.onSend(id, takes('PDNG'))
        bank.onStatus(id, after(late, notFound()))
        send()
        settled(1, 0)

        when: "the claim of the first status request runs out, and the next one is answered"
        timePasses(NOT_FOUND_COUNTS_AFTER)
        soon.eventually { assert bank.statusRequests(id).size() == 1 }
        timePasses('61 seconds')

        then:
        settled(1, 2)

        when:
        late.countDown()
        sleep(300)

        then:
        settled(1, 2)
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 1]
    }

    def "a status about another payment does not count"() {
        given:
        bank.onSend(id, takes('PDNG'))
        bank.onStatus(id, says(code, [paymentId: 'x', status: status]))
        send()
        settled(1, 0)

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then: "nothing is sent, nothing is final, and the bank is asked again in 5 minutes"
        settled(1, 1)
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 1]
        nextCheckIsIn(290_000, 300_000)
        errors().size() == 1

        where:
        code | status
        404  | 'NOT_FOUND'
        200  | 'RJCT'
        200  | 'ACSC'
    }

    def "a result stays when a later answer disagrees, and a person is told"() {
        given:
        def late = new CountDownLatch(1)
        bank.onSend(id, takes('PDNG'))
        bank.onStatus(id, after(late, says(200, [status: second])))
        send()
        settled(1, 0)

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)
        soon.eventually { assert bank.statusRequests(id).size() == 1 }
        bank.payments[id] = [paymentId: id, status: first]
        timePasses('61 seconds')
        soon.eventually { assert row().status == saved }
        late.countDown()
        soon.eventually { assert app.work('checkJob').freeCalls.availablePermits() == 200 }

        then:
        soon.eventually {
            assert messages() == answers
            assert errors().size() == answers.size()
        }
        row().status == saved

        where:
        first  | saved      | second | answers
        'ACSC' | 'PAID'     | 'RJCT' | ['RJCT']
        'RJCT' | 'FAILED'   | 'ACSC' | ['ACSC']
        'ACSC' | 'PAID'     | 'ACSC' | []
    }

    def "a repeat that waited too long is checked first, and a bank that #what gets #requests"() {
        given: "the bank said 5 minutes ago that it does not have the payment"
        if (hasIt) {
            bank.payments[id] = [paymentId: id, status: 'ACSC']
        }

        when:
        saveRepeat('5 minutes')

        then:
        soon.eventually { assert row().status == 'PAID' }
        row().sends == sends
        bank.requests.findAll { it.paymentId == id }*.method == requests

        where:
        what                | hasIt | sends | requests
        'has the payment'   | true  | 1     | ['GET']
        'does not have it'  | false | 2     | ['GET', 'POST']
    }

    def "a person is told of a time limit that passed while a repeat waited"() {
        given:
        bank.payments[id] = [paymentId: id, status: 'PDNG']

        when: "the limit passed 8 minutes ago, 10 minutes after the bank said that it does not have it"
        saveRepeat('18 minutes')

        then:
        settled(0, 1)
        errors().size() == 1
        errors().first().startsWith("Payment $id has no result since ")
    }

    def "a person is not told again of a time limit that passed before a repeat waited too long"() {
        given:
        bank.payments[id] = [paymentId: id, status: 'PDNG']

        when: "the answer that came 3 minutes after the limit told a person already"
        saveRepeat('6 minutes', id, '33 minutes')

        then:
        settled(0, 1)
        errors().empty
    }

    def "a person is told once of a time limit that passed just before the payment is sent again"() {
        given:
        bank.onSend(id, takes('PDNG'))

        when: "the limit passed 30 seconds ago, and half a minute before that the bank said that it does not have the payment"
        saveRepeat('1 minute', id, '29 minutes 30 seconds')

        then:
        settled(1, 0)
        errors().size() == 1

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(1, 1)
        errors().size() == 1
    }

    def "a person is told once of a time limit that passed before the bank says that it does not have the payment"() {
        given: "a bank that gets only the second send"
        bank.onSend(id, cutsTheConnection(false), takes('PDNG'))
        send()
        settled(1, 0)

        when:
        timePasses('33 minutes')

        then:
        settled(2, 1)
        row().sends == 2
        errors().size() == 1

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(2, 2)
        errors().size() == 1
    }

    private void send() {
        app.calls.send(payment(id))
    }

    private boolean nextCheckIsIn(long least, long most) {
        def millis = row().next_call_at.time - System.currentTimeMillis()
        millis > least && millis <= most
    }

    private List<String> messages() {
        jdbc.sql('SELECT code FROM bank_messages WHERE payment_id = ?').param(id).query(String).list()
    }
}
