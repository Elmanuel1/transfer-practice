package com.example.fictionalbankproxy

import com.example.bankproxy.BankDatabase
import com.example.bankproxy.models.payment.CompletedRequest
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.SendReply
import com.example.bankproxy.models.payment.StatusReply
import com.example.bankproxy.repositories.payment.PaymentRepository
import com.example.bankproxy.services.message.MessageService
import com.example.bankproxy.services.payment.PaymentService
import com.example.fictionalbank.FictionalBank
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.sun.net.httpserver.HttpExchange
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.BeanCreationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import spock.util.concurrent.PollingConditions

import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.Function

import static com.example.fictionalbank.FictionalBank.after
import static com.example.fictionalbank.FictionalBank.cutsTheConnection
import static com.example.fictionalbank.FictionalBank.says
import static com.example.fictionalbank.FictionalBank.takes

// The bank gets each payment once, whatever happens to the instances of the proxy. Each test starts its own instances, because it
// stops or kills one. Where nothing must happen, a test waits for 0.3 seconds: 6 times as long as the app waits before it looks for work.
// A call that is told to try again waits 0.05 seconds first, so it does not keep the busy machine busier.
class InstanceSpec extends FictionalBankSpecification {

    // Hundreds of calls start at once here, and on a slow machine some take longer than the short limits of the other tests. A setting
    // that is null is the one of production.
    static final Map<String, Object> PRODUCTION_LIMITS = ['bank-proxy.connect-timeout': null, 'bank-proxy.answer-timeout': null]

    /** With them, a send can reach the bank for 17 seconds: 5 until it starts, 2 to connect and 10 for the answer. */
    static final String NOT_FOUND_COUNTS_AFTER_IN_PRODUCTION = '3 minutes 17 seconds'

    def "two instances share the payments, and none is paid twice"() {
        given:
        def apps = [new ProxyApp(bank.url(), PRODUCTION_LIMITS), new ProxyApp(bank.url(), PRODUCTION_LIMITS)]
        def ids = (1..300).collect { UUID.randomUUID().toString() }
        ids.eachWithIndex { paymentId, i ->
            bank.onSend(paymentId, [takes('ACSC'), cutsTheConnection(), cutsTheConnection(false), says(500, 'down')][i % 4])
        }

        when: "each payment comes twice, once to each instance"
        ids.collectMany { paymentId -> apps.collect { app ->
            CompletableFuture.runAsync({ sendUntilSaved(app, paymentId) }, { Thread.startVirtualThread(it) })
        } }*.get(20, TimeUnit.SECONDS)

        then:
        soon.eventually { assert ids.every { bank.sends(it).size() == 1 } && open(ids) == 0 }

        when:
        ids.each { timePasses(NOT_FOUND_COUNTS_AFTER_IN_PRODUCTION, it) }

        then:
        soon.eventually { assert ids.every { row(it).status == 'PAID' } }
        ids.every { paymentId -> bank.taken.count { it == paymentId } == 1 }

        cleanup:
        apps*.close()
    }

    def "payments that are due together are picked in batches, and never more than calls are free"() {
        given:
        def ids = (1..60).collect { UUID.randomUUID().toString() }
        ids.each { saveUnsent(it) }
        sendIsDue(ids)
        def late = new CountDownLatch(1)
        ids.each { bank.onSend(it, after(late, takes('ACSC'))) }

        when: "the bank does not answer yet"
        def app = new ProxyApp(bank.url(), ['bank-proxy.open-calls': 45, 'bank-proxy.batch-size': 20, 'bank-proxy.answer-timeout': '10s'])
        soon.eventually { assert ids.count { bank.sends(it).size() == 1 } == 45 }
        sleep(300)

        then: "each statement saves one time for all that it picks, and the rest is left to other instances"
        ids.collect { row(it).last_sent_at }.findAll().countBy { it }.values().sort() == [5, 20, 20]
        open(ids) == 45

        when:
        late.countDown()

        then:
        soon.eventually { assert ids.every { row(it).status == 'PAID' } }
        ids.every { bank.sends(it).size() == 1 }

        cleanup:
        late.countDown()
        app?.close()
    }

    def "two instances share the payments that are due together, and each is sent once"() {
        given:
        def ids = (1..600).collect { UUID.randomUUID().toString() }
        ids.each { saveUnsent(it) }
        def apps = [new ProxyApp(bank.url(), PRODUCTION_LIMITS), new ProxyApp(bank.url(), PRODUCTION_LIMITS)]

        when:
        sendIsDue(ids)

        then:
        soon.eventually { assert ids.every { bank.sends(it).size() == 1 } && open(ids) == 0 }
        ids.countBy { bank.sends(it).size() } == [1: 600]

        cleanup:
        apps*.close()
    }

    def "two instances share the status requests, and the bank gets each once"() {
        given:
        def ids = (1..300).collect { UUID.randomUUID().toString() }
        ids.each {
            saveUnsent(it)
            bank.payments[it] = [paymentId: it, status: 'ACSC']
        }
        def apps = [new ProxyApp(bank.url(), PRODUCTION_LIMITS), new ProxyApp(bank.url(), PRODUCTION_LIMITS)]

        when: "all are due at the same moment"
        jdbc.sql("""
                UPDATE payments SET status = 'IN_PROGRESS', sends = 1, first_sent_at = now() - INTERVAL '1 hour', last_sent_at = now() - INTERVAL '1 hour',
                    next_call = 'FIND_STATUS', next_call_at = now() WHERE id = ANY (?)""").param(ids as String[]).update()

        then:
        soon.eventually { assert ids.every { row(it).status == 'PAID' } }
        ProxyApp.awaitIdle()
        ids.countBy { bank.statusRequests(it).size() } == [1: 300]

        cleanup:
        apps*.close()
    }

    def "of many payments that are sent and cancelled at the same moment, each is paid once or never reaches the bank"() {
        given:
        def ids = (1..200).collect { UUID.randomUUID().toString() }
        ids.each {
            saveUnsent(it)
            // The send stays open for 0.05 seconds while cancellations arrive. Until then, this bank says that it does not have the payment, as a real one would.
            bank.onSend(it) { FictionalBank slow, HttpExchange call, String paymentId ->
                sleep(50)
                takes('ACSC')(slow, call, paymentId)
            }
        }
        // 5 sends are open at a time. So the last of the 180 that are due goes out after 1.75 seconds, and cancellations come before.
        def app = new ProxyApp(bank.url(), PRODUCTION_LIMITS + ['bank-proxy.open-calls': 5])

        when: "the app sends them in this order, the last ones only in an hour, and the customers cancel from the other end"
        jdbc.sql("""
                UPDATE payments SET next_call_at = now() - (200 - position) * INTERVAL '1 millisecond' + CASE WHEN position > 180 THEN INTERVAL '1 hour' ELSE INTERVAL '0' END
                FROM unnest(?) WITH ORDINALITY AS due (due_id, position) WHERE id = due_id""").param(ids as String[]).update()
        soon.eventually { assert row(ids.first()).sends == 1 }
        ids.reverse().collect { each -> Thread.startVirtualThread { app.calls.requestCancellation(cancellation('10.50', each)) } }*.join()

        then:
        def saved = [:]
        new PollingConditions(timeout: 5, delay: 0.1).eventually {
            jdbc.sql('SELECT id, status FROM payments WHERE id = ANY (?)').param(ids as String[]).query().listOfRows().each { saved[it.id] = it.status }
            assert saved.values().every { it in ['PAID', 'CANCELLED'] }
        }
        def wrong = ids.findAll { each -> bank.taken.count { it == each } != (saved[each] == 'PAID' ? 1 : 0) }
        wrong.empty

        and: "each side came first for some, so they met in between"
        saved[ids.first()] == 'PAID'
        ids.take(180).any { saved[it] == 'CANCELLED' }

        cleanup:
        app?.close()
    }

    def "a payment that an instance saved and did not send is taken by another one within 2 seconds"() {
        given:
        def first = new ProxyProcess(bank.url(), ['bank-proxy.open-calls': 0])
        def second = new ProxyApp(bank.url(), ['bank-proxy.poll-every': '1s', 'bank-proxy.open-calls': 1])

        when:
        first.send(payment(id))
        def saved = System.nanoTime()
        first.kill()

        then:
        settled(1, 0)
        bank.sends(id).first().at - saved < TimeUnit.SECONDS.toNanos(2)
        row().status == 'PAID'

        cleanup:
        first?.kill()
        second?.close()
    }

    def "after an instance is killed while the bank #what, the next one asks before it does anything else"() {
        given:
        def never = new CountDownLatch(1)
        bank.onSend(id, after(never, takes('ACSC')))
        def first = new ProxyProcess(bank.url())
        first.send(payment(id))
        soon.eventually { assert bank.sends(id).size() == 1 }

        when:
        first.kill()
        if (bankHasIt) {
            bank.payments[id] = [paymentId: id, status: 'ACSC']
        }
        def second = new ProxyApp(bank.url())
        sleep(300)

        then: "the send is saved, so nobody sends it a second time"
        bank.sends(id).size() == 1
        row().subMap('status', 'sends') == [status: 'IN_PROGRESS', sends: 1]

        when:
        timePasses(NOT_FOUND_COUNTS_AFTER)

        then:
        settled(sends, 1)
        row().status == 'PAID'
        bank.requests.findAll { it.paymentId == id }*.method == ['POST', 'GET', 'POST'].take(sends + 1)

        cleanup:
        first?.kill()
        second?.close()

        where:
        what                | bankHasIt | sends
        'has the payment'   | true      | 1
        'lost the payment'  | false     | 2
    }

    def "answers that come in one moment are all saved, also with few connections to the database"() {
        given:
        def ids = (1..200).collect { UUID.randomUUID().toString() }
        ids.each { saveUnsent(it) }
        sendIsDue(ids)
        def together = new CountDownLatch(1)
        ids.each { bank.onSend(it, after(together, takes('ACSC'))) }
        def app = new ProxyApp(bank.url(), PRODUCTION_LIMITS + ['spring.datasource.hikari.maximum-pool-size': 3])
        soon.eventually { assert ids.every { bank.sends(it).size() == 1 } }

        and: "a database that lets nobody save one for longer than the second that a thread waits for a connection"
        def other = BankDatabase.dataSource().connection
        other.autoCommit = false
        JdbcClient.create(new SingleConnectionDataSource(other, true))
                .sql('SELECT id FROM payments WHERE id = ANY (?) FOR NO KEY UPDATE').param(ids as String[]).query(String).list()

        when:
        together.countDown()
        sleep(1300)
        other.rollback()

        then:
        soon.eventually { assert ids.every { row(it).status == 'PAID' } }

        cleanup:
        together.countDown()
        other?.close()
        app?.close()
    }

    def "of two answers about one payment that are saved together, only the one of the last claim counts, and it is due to be sent again once"() {
        given: "an instance that calls no bank by itself"
        def app = new ProxyApp(bank.url(), ['bank-proxy.open-calls': 0])
        def paymentService = app.context.getBean(PaymentService)
        saveUnsent()

        and: "it is the one that is due longest, also when other tests left some"
        timePasses('10 days')
        def send = paymentService.saveNextSends(1).first()
        timePasses('10 days')
        def claimed = paymentService.claimNextChecks(1).first()
        assert [send.claimed().id().value(), claimed.id().value()] == [id, id]
        def old = new CompletedRequest.CreditTransfer(send.claimed(), new SendReply.Failed('AC04'))
        def last = new CompletedRequest.StatusRequest(claimed, new StatusReply.NotFound())

        when:
        paymentService.saveReplies(oldFirst ? [old, last] : [last, old])

        then: "the next call is a send, for any instance, and it is not counted yet"
        def first = row()
        first.subMap('status', 'sends', 'next_call', 'claimed_until', 'reason_code') ==
                [status: 'IN_PROGRESS', sends: 1, next_call: 'SEND', claimed_until: null, reason_code: null]

        when: "another look comes before the send is over"
        def sends = paymentService.saveNextSends(200).findAll { it.claimed().id().value() == id }
        def again = paymentService.saveNextSends(200).findAll { it.claimed().id().value() == id }

        then:
        sends.size() == 1
        sends.first().claimed().payment().count().sends() == 2
        again.empty
        with(row()) {
            subMap('status', 'sends', 'next_call') == [status: 'IN_PROGRESS', sends: 2, next_call: 'FIND_STATUS']
            first_sent_at == first.first_sent_at
            next_call_at.time - last_sent_at.time == 187_000
        }

        cleanup:
        app?.close()

        where:
        oldFirst << [true, false]
    }

    def "each job takes only the payments whose next call is its own"() {
        given: "an instance that calls no bank by itself"
        def app = new ProxyApp(bank.url(), ['bank-proxy.open-calls': 0])
        def paymentService = app.context.getBean(PaymentService)
        def (send, check, cancel) = (1..3).collect { UUID.randomUUID().toString() }
        [send, check, cancel].each { saveRepeat('0 seconds', it) }
        timePasses('5 minutes', check)
        soon.eventually { assert row(check).next_call == 'FIND_STATUS' }
        app.calls.requestCancellation(cancellation('10.50', cancel))
        def ours = { claimed -> claimed*.id()*.value().findAll { it in [send, check, cancel] } }

        expect:
        ours(paymentService.claimNextCancellations(200)) == [cancel]
        ours(paymentService.claimNextChecks(200)) == [check]
        ours(paymentService.saveNextSends(200)*.claimed()) == [send]

        cleanup:
        app?.close()
    }

    def "a batch locks its payments in the order of their ids, and another instance skips its messages"() {
        given: "an instance that looks for messages only once, when it starts"
        def app = new ProxyApp(bank.url(), ['bank-proxy.poll-every': '1h'])
        ProxyApp.awaitIdle()
        def messageService = app.context.getBean(MessageService)
        def (first, second, third) = ['a', 'b', 'c'].collect { it + UUID.randomUUID().toString().substring(1) }
        [first, second, third].each { saveUnsent(it) }
        paidMessages(second, 1)
        paidMessages(first, 1)

        when: "a batch waits for the first payment, although its message came last"
        def batch
        def meanwhile = whileLocked("SELECT 1 FROM payments WHERE id = '$first' FOR UPDATE") {
            batch = CompletableFuture.supplyAsync { messageService.processNext(50) }
            soon.eventually { assert jdbc.sql('SELECT count(*) FROM pg_locks WHERE NOT granted').query(Integer).single() == 1 }
            paidMessages(third, 1)
            [jdbc.sql('SELECT id FROM payments WHERE id = ? FOR UPDATE NOWAIT').param(second).query(String).single(),
             CompletableFuture.supplyAsync { messageService.processNext(50) }.get(5, TimeUnit.SECONDS), unprocessed(third)]
        }

        then:
        meanwhile == [second, 1, 0]
        batch.get(5, TimeUnit.SECONDS) == 2

        cleanup:
        app?.close()
    }

    def "a full batch of messages is followed by the next one at once"() {
        given:
        saveUnsent()
        paidMessages(id, 120)

        when: "an instance that looks for messages only once, when it starts"
        def app = new ProxyApp(bank.url(), ['bank-proxy.poll-every': '1h'])

        then:
        soon.eventually { assert unprocessed(id) == 0 }

        cleanup:
        app?.close()
    }

    def "an instance that stops begins no other batch"() {
        given:
        saveUnsent()
        paidMessages(id, 100_000)

        def app = new ProxyApp(bank.url())

        when:
        def start = System.nanoTime()
        app.close()

        then: "it does not go on until the limit of 15 seconds"
        TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 10
        unprocessed(id) > 0

        cleanup:
        jdbc.sql('DELETE FROM bank_messages WHERE payment_id = ?').param(id).update()
    }

    def "an answer that contradicts the result of another one in the same batch is saved, and a person is called"() {
        given: "an instance that calls no bank by itself"
        def app = new ProxyApp(bank.url(), ['bank-proxy.open-calls': 0])
        def paymentService = app.context.getBean(PaymentService)
        saveUnsent()
        timePasses('10 days')
        def send = paymentService.saveNextSends(1).first()
        timePasses('10 days')
        def claimed = paymentService.claimNextChecks(1).first()
        assert [send.claimed().id().value(), claimed.id().value()] == [id, id]

        when:
        paymentService.saveReplies([
                new CompletedRequest.StatusRequest(claimed, new StatusReply.Paid()),
                new CompletedRequest.CreditTransfer(send.claimed(), new SendReply.Failed('AC04')),
        ])

        then:
        row().status == 'PAID'
        jdbc.sql('SELECT count(*) FROM bank_messages WHERE payment_id = ?').param(id).query(Integer).single() == 1
        app.context.getBean(MeterRegistry).get('bank.answers.rejected').counter().count() == 1

        cleanup:
        app?.close()
    }

    def "transactions that save answers about the same payments never wait for each other in a circle"() {
        given: "an instance that calls no bank by itself, and rows that are not in the order of their ids"
        def app = new ProxyApp(bank.url(), ['bank-proxy.open-calls': 0])
        def ids = (1..200).collect { UUID.randomUUID().toString() }
        ids.each { saveUnsent(it) }
        def paymentIds = ids.collect { new PaymentId(it) }
        def database = app.context.getBean(Database)
        def paymentRepository = app.context.getBean(PaymentRepository)
        def client = app.context.getBean(JdbcClient)

        when: "PostgreSQL finds the rows by their ids for one, and in the order of the table for the other"
        def locked = ['enable_seqscan', 'enable_indexscan'].collect { notUsed ->
            CompletableFuture.supplyAsync({
                (1..50).collect {
                    database.inTransaction({ DbTransaction tx ->
                        client.sql("SET LOCAL $notUsed = off".toString()).update()
                        client.sql('SET LOCAL enable_bitmapscan = off').update()
                        paymentRepository.findAllForUpdate(tx, paymentIds).size()
                    } as Function)
                }
            }, { Thread.startVirtualThread(it) })
        }*.get(20, TimeUnit.SECONDS)

        then:
        locked.flatten().every { it == 200 }

        cleanup:
        app?.close()
    }

    def "after an instance is killed with a whole batch at the bank, the next one asks about each before it sends any again"() {
        given: "a bank that has every second one"
        def ids = (1..50).collect { UUID.randomUUID().toString() }
        ids.each { saveUnsent(it) }
        def never = new CountDownLatch(1)
        ids.each { bank.onSend(it, after(never, takes('ACSC'))) }
        def first = new ProxyProcess(bank.url())
        first.awaitStart()
        sendIsDue(ids)
        soon.eventually { assert ids.every { bank.sends(it).size() == 1 } }

        when:
        first.kill()
        def atTheBank = ids.findAll { ids.indexOf(it) % 2 }
        atTheBank.each { bank.payments[it] = [paymentId: it, status: 'ACSC'] }
        ids.each { timePasses(NOT_FOUND_COUNTS_AFTER, it) }
        def second = new ProxyApp(bank.url())

        then:
        soon.eventually { assert ids.every { row(it).status == 'PAID' } }
        ids.every { paymentId ->
            bank.requests.findAll { it.paymentId == paymentId }*.method == (paymentId in atTheBank ? ['POST', 'GET'] : ['POST', 'GET', 'POST'])
        }

        cleanup:
        first?.kill()
        second?.close()
    }

    def "an app that stops lets its open calls end"() {
        given:
        def late = new CountDownLatch(1)
        bank.onSend(id, after(late, takes('ACSC')))
        def app = new ProxyApp(bank.url())
        app.calls.send(payment(id))
        soon.eventually { assert bank.sends(id).size() == 1 }

        when:
        def work = ProxyApp.JOBS.collect { app.work(it) }
        def stop = CompletableFuture.runAsync { app.close() }
        soon.eventually { assert work.every { it.picker.shutdown } }

        then:
        !stop.done

        when:
        late.countDown()
        stop.get(5, TimeUnit.SECONDS)

        then:
        row().status == 'PAID'
    }

    def "a bank whose address has a path gets a valid signature, and a claim finer than the table can save still counts"() {
        given:
        def app = new ProxyApp(bank.url() + '/api/', ['bank-proxy.claim-for': 'PT60.000000001S'])

        when:
        app.calls.send(payment(id))

        then:
        soon.eventually { assert row().status == 'PAID' }

        cleanup:
        app?.close()
    }

    def "the metrics say which bank they are about, and which instance sent them"() {
        given:
        def app = new ProxyApp(bank.url(), ['bank-proxy.bank': 'NORTH', 'bank-proxy.open-calls': 0])

        expect:
        sentWithEachMetric(app, 'bank') == 'NORTH'
        sentWithEachMetric(app, 'service.instance.id') ==~ /[0-9a-f-]{36}/

        cleanup:
        app?.close()
    }

    private static String sentWithEachMetric(ProxyApp app, String attribute) {
        app.context.environment.getProperty("management.opentelemetry.resource-attributes[$attribute]", String)
    }

    def "the app does not start with the address '#url' of a bank"() {
        when:
        new ProxyApp(url)

        then:
        def refused = thrown(BeanCreationException)
        refused.rootCause.message.contains(reason)

        where:
        url                   | reason
        'http://bank.example' | 'bank-proxy.url must begin with https'
        'bank'                | 'bank-proxy.url must begin with https'
        ''                    | 'must not be null'
    }

    def "the app does not start when #setting is empty or not set at all"() {
        when:
        new ProxyApp(bank.url(), [(setting): value])

        then:
        def refused = thrown(BeanCreationException)
        refused.rootCause.message.contains('must not be blank')

        where:
        [setting, value] << [['bank-proxy.bank', 'fictional-bank.key', 'fictional-bank.webhook-key'], ['', null]].combinations()
    }

    def "a bank that never finishes a secured connection is no answer after the time limit for connecting"() {
        given:
        def silent = new ServerSocket(0, 1, InetAddress.getByName('127.0.0.1'))
        def app = new ProxyApp("https://127.0.0.1:$silent.localPort", ['bank-proxy.answer-timeout': '20s', 'bank-proxy.send-valid-for': '20s'])

        when:
        app.calls.send(payment(id))

        then: "within 5 seconds, although the limit for the answer is 20"
        soon.eventually {
            assert row().subMap('claimed_until', 'status') == [claimed_until: null, status: 'IN_PROGRESS']
        }

        cleanup:
        app?.close()
        silent.close()
    }

    // On a busy machine a call can wait too long for the database, and is told to try again.
    private static void sendUntilSaved(ProxyApp app, String paymentId) {
        def end = Instant.now().plusSeconds(20)
        while (true) {
            try {
                app.calls.send(payment(paymentId))
                return
            } catch (StatusRuntimeException failed) {
                if (failed.status.code != Status.Code.UNAVAILABLE || Instant.now().isAfter(end)) {
                    throw failed
                }
                sleep(50)
            }
        }
    }

    private int open(List<String> ids) {
        jdbc.sql('SELECT count(*) FROM payments WHERE id IN (:ids) AND claimed_until IS NOT NULL').param('ids', ids).query(Integer).single()
    }

    private void paidMessages(String paymentId, int count) {
        jdbc.sql("""INSERT INTO bank_messages (message_id, payment_id, code, type, amount, currency)
                    SELECT :id || number, :id, 'ACSC', 'PAYMENT_PAID', 10.50, 'USD' FROM generate_series(1, :count) number""")
                .param('id', paymentId).param('count', count).update()
    }

    private int unprocessed(String paymentId) {
        jdbc.sql('SELECT count(*) FROM bank_messages WHERE payment_id = ? AND processed_at IS NULL').param(paymentId).query(Integer).single()
    }
}
