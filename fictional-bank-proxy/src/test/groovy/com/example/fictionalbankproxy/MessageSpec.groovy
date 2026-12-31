package com.example.fictionalbankproxy

import ch.qos.logback.classic.spi.ThrowableProxyUtil
import com.example.bank.generated.CancelRequest
import com.example.bank.generated.ConfirmReturnRequest
import com.example.bank.generated.FindReturnsRequest
import com.example.bank.generated.Money
import com.example.bank.generated.RequestCancellationRequest
import com.example.bank.generated.Return
import com.example.fictionalbank.FictionalBank
import com.example.bankproxy.BankDatabase
import com.example.bankproxy.services.message.MessageService
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import spock.lang.AutoCleanup
import spock.lang.Shared

import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch

import static com.example.fictionalbank.FictionalBank.after
import static com.example.fictionalbank.FictionalBank.cutsTheConnection
import static com.example.fictionalbank.FictionalBank.notFound
import static com.example.fictionalbank.FictionalBank.says
import static com.example.fictionalbank.FictionalBank.takes

// What a bank reports by itself.
class MessageSpec extends FictionalBankSpecification {

    @Shared
    @AutoCleanup
    ProxyApp app = new ProxyApp(bank.url())

    def "'paid' is final, and the same message again changes nothing"() {
        given:
        inProgress()
        def message = status('ACSC')

        expect:
        report(message) == 200
        row().subMap('status', 'next_call') == [status: 'PAID', next_call: null]
        report(message) == 200
        messages()*.code == ['ACSC']
        errors().empty
        bank.statusRequests(id).empty
    }

    def "'failed' gives no money back before the bank says it again when it is asked"() {
        given:
        inProgress()
        bank.payments[id] = [paymentId: id, status: says]

        when:
        def answer = report(status('RJCT', [reasonCode: 'AC04']))

        then:
        answer == 200
        settled(1, 1)
        row().subMap('status', 'reason_code') == [status: saved, reason_code: null]
        errors().empty

        where:
        says   | saved
        'RJCT' | 'NOT_PAID'
        'PDNG' | 'IN_PROGRESS'
        'ACSC' | 'PAID'
    }

    def "a person is told once when the bank reports 'paid' after 'failed'"() {
        given: "the bank says that the payment is in progress when it is asked"
        inProgress()
        report(status('RJCT'))
        report(status('RJCT'))

        when:
        report(status('ACSC'))
        report(status('ACSC'))

        then:
        row().status == 'PAID'
        errors() == ["Payment $id is PAID, and the bank reported RJCT before".toString()]
    }

    def "a person is told once when 'failed' is saved already and comes after 'paid'"() {
        given:
        inProgress()

        when:
        jdbc.sql("""INSERT INTO bank_messages (message_id, payment_id, code, type, amount, currency)
                    VALUES (:id || 1, :id, 'ACSC', 'PAYMENT_PAID', 10.50, 'USD'), (:id || 2, :id, 'RJCT', 'PAYMENT_FAILED', 10.50, 'USD')""").param('id', id).update()

        then:
        soon.eventually { assert messages()*.processed_at.every() }
        row().status == 'PAID'
        errors() == ["Payment $id is PAID, and the bank reports RJCT".toString()]
    }

    def "nobody is told when the money comes back after 'failed'"() {
        given: "the bank says that the payment is in progress when it is asked"
        inProgress()
        report(status('RJCT'))

        when:
        report(message('RETURN', 'RTND'))

        then:
        row().status == 'PAID'
        returns().size() == 1
        errors().empty
    }

    def "#code changes nothing about a payment in progress"() {
        given:
        inProgress()
        def before = row()

        expect:
        report(status(code)) == 200
        row() == before
        messages()*.code == [code]
        errors().size() == calls

        where:
        code   | calls
        'PDNG' | 0
        'WHAT' | 1
    }

    def "a result that comes while the bank still answers the send counts, and the answer changes nothing"() {
        given:
        def open = new CountDownLatch(1)
        bank.onSend(id, after(open, takes('PDNG')))
        app.calls.send(payment(id))
        soon.eventually { assert bank.sends(id).size() == 1 }

        when:
        report(status('ACSC'))
        open.countDown()
        settled(1, 0)
        idle()

        then:
        row().status == 'PAID'
        errors().empty
    }

    def "a message that disagrees with the result changes nothing, and a person is told"() {
        given:
        bank.onSend(id, takes(first))
        app.calls.send(payment(id))
        soon.eventually { assert row().status == saved }

        expect:
        report(status(then)) == 200
        row().status == saved
        messages()*.code == [then]
        errors() == ["Payment $id is $saved, and the bank reports $then".toString()]

        where:
        first  | then   | saved
        'ACSC' | 'RJCT' | 'PAID'
        'RJCT' | 'ACSC' | 'NOT_PAID'
    }

    def "a message that cannot be saved gets 503, and counts when the bank sends it again"() {
        given:
        inProgress()
        def message = status('ACSC')

        when: "nobody can write to the table"
        def answer = whileLocked('LOCK TABLE bank_messages IN SHARE MODE') { send(message) }

        then:
        answer == 503
        row().status == 'IN_PROGRESS'
        messages().empty

        and:
        report(message) == 200
        row().status == 'PAID'
    }

    def "the bank gets its answer while somebody else has the payment locked, and the message counts after that"() {
        given:
        inProgress()

        when:
        def saved = whileLocked("SELECT 1 FROM payments WHERE id = '$id' FOR UPDATE") {
            [send(status('ACSC')), row().status, messages()*.processed_at]
        }

        then:
        saved == [200, 'IN_PROGRESS', [null]]
        soon.eventually { assert row().status == 'PAID' }
    }

    def "the messages of one payment keep their order, and a later one waits while an earlier one fails"() {
        given:
        inProgress()
        jdbc.sql("""INSERT INTO bank_messages (message_id, payment_id, code, type, amount, currency)
                    VALUES (?, ?, 'ACSC', 'OF_A_NEWER_VERSION', 10.50, 'USD')""").params(id, id).update()

        when: "the worker has looked at both twice"
        send(message('RETURN', 'RTND'))
        def before = failures()
        soon.eventually { assert failures() >= before + 2 }

        then:
        messages()*.processed_at == [null, null]
        row().status == 'IN_PROGRESS'

        when:
        jdbc.sql("UPDATE bank_messages SET type = 'PAYMENT_PAID' WHERE message_id = ?").param(id).update()

        then:
        soon.eventually { assert messages()*.processed_at.every() }
        messages()[0].processed_at.before(messages()[1].processed_at)
        returns().size() == 1
        errors().empty
    }

    def "a message that is saved late, when the worker has gone past it, still comes before the next one of its payment"() {
        given:
        def other = UUID.randomUUID().toString()
        [id, other].each {
            bank.onSend(it, takes('PDNG'))
            app.calls.send(payment(it))
        }
        soon.eventually { assert [id, other].every { bank.sends(it).size() == 1 && row(it).claimed_until == null } }
        def late = BankDatabase.dataSource().connection
        late.autoCommit = false
        def insert = """INSERT INTO bank_messages (message_id, payment_id, code, type, amount, currency)
                        SELECT type || payment_id, payment_id, 'ACSC', type, 10.50, 'USD'
                        FROM (VALUES ('%s', '%s'), ('%s', '%s')) message (payment_id, type) WHERE type <> ''"""

        when: "the worker waits for the other payment, after it has read past the id of the late message"
        late.createStatement().execute(insert.formatted(id, 'PAYMENT_PAID', id, ''))
        whileLocked("SELECT 1 FROM payments WHERE id = '$other' FOR UPDATE") {
            jdbc.sql(insert.formatted(other, 'PAYMENT_PAID', other, 'MONEY_RETURNED')).update()
            soon.eventually { assert jdbc.sql('SELECT count(*) FROM pg_locks WHERE NOT granted').query(Integer).single() > 0 }
            late.commit()
            jdbc.sql(insert.formatted(id, 'MONEY_RETURNED', id, '')).update()
        }

        then:
        soon.eventually { assert messages()*.processed_at.every() }
        messages()*.type == ['PAYMENT_PAID', 'MONEY_RETURNED']
        messages()[0].processed_at.before(messages()[1].processed_at)
        errors().empty

        cleanup:
        late?.close()
    }

    def "more messages that fail than fit in a batch hold up no other payment, and the log and a metric tell of them"() {
        given:
        inProgress()
        def size = app.context.environment.getRequiredProperty('bank-proxy.batch-size', Integer) + 1
        jdbc.sql("""INSERT INTO bank_messages (message_id, payment_id, code, type)
                    SELECT :id || number, :id || number, 'ACSC', 'OF_A_NEWER_VERSION' FROM generate_series(1, :size) number""").param('id', id).param('size', size).update()

        expect:
        report(status('ACSC')) == 200
        row().status == 'PAID'
        soon.eventually { assert failures() >= size }
        app.context.getBean(MeterRegistry).get('bank.messages.oldest.age').meter().measure().first().value > 0

        cleanup:
        jdbc.sql("DELETE FROM bank_messages WHERE type = 'OF_A_NEWER_VERSION'").update()
    }

    def "a message counts as processed only together with what it changes"() {
        given:
        inProgress()

        when: "the payment can change, and the return cannot be saved"
        def meanwhile = whileLocked('LOCK TABLE returns IN SHARE MODE') {
            send(message('RETURN', 'RTND'))
            soon.eventually { assert failures() == 1 }
            [row().status, messages()*.processed_at]
        }

        then:
        meanwhile == ['IN_PROGRESS', [null]]
        soon.eventually { assert messages()*.processed_at.every() }
        returns().size() == 1
        errors().empty
    }

    def "two instances share the messages, and none is processed twice"() {
        given:
        def other = new ProxyApp(bank.url())
        def ids = (1..60).collect { UUID.randomUUID().toString() }
        ids.each {
            bank.onSend(it, takes('PDNG'))
            app.calls.send(payment(it))
        }
        soon.eventually { assert ids.every { bank.sends(it).size() == 1 && row(it).claimed_until == null } }

        when: "the bank says of each that it paid, and then that the money came back"
        jdbc.sql("""INSERT INTO bank_messages (message_id, payment_id, code, type, amount, currency)
                    SELECT type || payment_id, payment_id, 'ACSC', type, 10.50, 'USD'
                    FROM unnest(:ids) payment_id CROSS JOIN unnest(ARRAY['PAYMENT_PAID', 'MONEY_RETURNED']) WITH ORDINALITY kind (type, position)
                    ORDER BY position""").param('ids', ids as String[]).update()

        then: "a second return of one payment would be an error in the log"
        soon.eventually { assert ids.every { row(it).returned_at != null } }
        ids.every { row(it).status == 'PAID' }
        errors().empty

        cleanup:
        other?.close()
    }

    def "a message with a reason that no list has is saved without it, and a person is told"() {
        given:
        inProgress()
        bank.payments[id] = [paymentId: id, status: 'PDNG']

        expect:
        report(message(type, code, [reasonCode: 'x' * 65])) == 200
        messages()*.reason_code == [null]
        errors().first().startsWith('The bank gave the unknown reason ')

        where:
        type     | code
        'STATUS' | 'RJCT'
        'RETURN' | 'RTND'
    }

    def "a message that an instance saved before it stopped is processed by another one"() {
        given:
        inProgress()

        when:
        jdbc.sql("""INSERT INTO bank_messages (message_id, payment_id, code, type, amount, currency)
                    VALUES (?, ?, 'ACSC', 'PAYMENT_PAID', 10.50, 'USD')""").params(id, id).update()

        then:
        soon.eventually { assert row().status == 'PAID' }
    }

    def "an answer to a call, and a message of the version before, are not processed again"() {
        given:
        inProgress()

        when:
        jdbc.sql("INSERT INTO bank_messages (message_id, payment_id, code) VALUES (?, ?, 'ACSC'), (NULL, ?, 'ACSC')").params(id, id, id).update()

        then:
        app.context.getBean(MessageService).findUnprocessed(0, Long.MAX_VALUE, 100).empty
        row().status == 'IN_PROGRESS'
    }

    def "a message about #what changes nothing, and a person is told"() {
        given:
        inProgress()
        def before = row()

        expect:
        report(status('ACSC', wrong)) == 200
        row() == before
        errors().size() == 1

        where:
        what                 | wrong
        'an unknown payment' | [paymentId: 'unknown-' + UUID.randomUUID()]
        'another amount'     | [amount: '10.51']
        'another currency'   | [currency: 'EUR']
        'an amount that would fit once it is rounded' | [amount: '10.5004']
    }

    def "when the bank reports #code for a payment that #we, it is saved as found there, never sent, and a person is told"() {
        given:
        bank.onStatus(id, *([says(500, 'error')] * 2))
        bank.payments[id] = [paymentId: id, status: 'ACSC']
        if (asked) {
            app.calls.cancel(CancelRequest.newBuilder().setPaymentId(id).setAmount(money()).build())
            settled(0, 1)
        } else {
            saveUnsent()
        }

        expect:
        report(message(type, code)) == 200
        row().sends == 3
        errors().first() == "Payment $id is at the bank, and was never sent".toString()
        returns().size() == listed
        settled(0, statusRequests)
        row().status == saved
        jdbc.sql('SELECT count(*) FROM cancellation_requests WHERE payment_id = ?').param(id).query(Integer).single() == 0

        where:
        type     | code   | asked | statusRequests | saved         | listed
        'STATUS' | 'ACSC' | true  | 2              | 'IN_PROGRESS' | 0
        'STATUS' | 'PDNG' | false | 1              | 'IN_PROGRESS' | 0
        'RETURN' | 'RTND' | true  | 1              | 'PAID'        | 1
        'RETURN' | 'RTND' | false | 0              | 'PAID'        | 1
        we = asked ? 'we want to cancel' : 'waits to be sent'
    }

    def "a person is told of a time limit that passed before #what, although the status request for it is late"() {
        given: "an instance that took the payment and stopped"
        inProgress()
        jdbc.sql("UPDATE payments SET claimed_until = now() + INTERVAL '1 hour' WHERE id = ?").param(id).update()
        timePasses('36 minutes')

        when:
        requested ? app.calls.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id).setAmount(money()).build()) : report(status('RJCT'))

        then:
        errors().size() == 1
        errors().first().startsWith("Payment $id has no result since ")

        where:
        what                     | requested
        "the customer's request" | true
        "'failed' in a message"  | false
    }

    def "an answer to a cancellation request that never went out changes nothing, and a person is told"() {
        given:
        bank.onStatus(id, says(500, 'error'), says(500, 'error'))
        app.calls.cancel(CancelRequest.newBuilder().setPaymentId(id).setAmount(money()).build())
        settled(0, 1)

        expect:
        report(message('CANCELLATION', 'CNCL')) == 200
        row().status == 'PENDING'
        errors().size() == 1
    }

    def "'failed' that comes while the bank is asked for the status leads to one more status request at once"() {
        given:
        def open = new CountDownLatch(1)
        inProgress()
        bank.onStatus(id, after(open, says(200, [status: 'PDNG'])))
        bank.payments[id] = [paymentId: id, status: 'RJCT']
        timePasses(NOT_FOUND_COUNTS_AFTER)
        soon.eventually { assert bank.statusRequests(id).size() == 1 }

        when:
        report(status('RJCT'))
        open.countDown()

        then:
        settled(1, 2)
        row().status == 'NOT_PAID'
    }

    def "an answer to a cancellation request that disagrees with the message before it is saved, and a person is told"() {
        given:
        def open = new CountDownLatch(1)
        inProgress()
        bank.onCancellation(id, after(open, says(200, [status: 'RJCR', reasonCode: 'LEGL'])))
        bank.onStatus(id, says(200, [status: 'PDNG']))
        app.calls.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id).setAmount(money()).build())
        soon.eventually { assert bank.cancellations(id).size() == 1 }

        when:
        report(message('CANCELLATION', 'CNCL'))
        open.countDown()
        settled(1, 1)

        then:
        request().subMap('status', 'answer') == [status: 'ACCEPTED', answer: 'CNCL']
        messages()*.code == ['CNCL', 'RJCR']
        errors() == ["Payment $id is IN_PROGRESS, and the bank says RJCR".toString()]
    }

    def "a message is refused with 401 when #what"() {
        given:
        inProgress()

        expect:
        FictionalBank.report(app.messagePort(), status('ACSC'), Instant.now() + time, key) == 401
        row().status == 'IN_PROGRESS'
        messages().empty

        where:
        what                                  | time                     | key
        'another key signed it'               | Duration.ZERO            | 'another key'
        'our own key signed it'               | Duration.ZERO            | FictionalBank.KEY
        'it is older than 5 minutes'          | Duration.ofSeconds(-302) | FictionalBank.WEBHOOK_KEY
        'its time is 5 minutes in the future' | Duration.ofSeconds(302)  | FictionalBank.WEBHOOK_KEY
    }

    def "a signed message with the time #time is refused with 401"() {
        expect:
        FictionalBank.post(app.messagePort(), '{}', time) == 401

        where:
        time << ['now', '9' * 18, '9' * 30]
    }

    def "a message without a signature is refused with 401"() {
        when:
        def call = new URI("http://127.0.0.1:${app.messagePort()}/bank-messages").toURL().openConnection() as HttpURLConnection
        call.doOutput = true
        call.outputStream.withCloseable { it << '{}' }

        then:
        call.responseCode == 401
    }

    def "a message of 4 minutes ago still counts"() {
        given:
        inProgress()

        expect:
        FictionalBank.report(app.messagePort(), status('ACSC'), Instant.now() - Duration.ofMinutes(4)) == 200
        soon.eventually { assert row().status == 'PAID' }
    }

    def "a signed message #what gets #answer"() {
        expect:
        FictionalBank.post(app.messagePort(), body) == answer

        where:
        what                     | body                                                                                  | answer
        'that is not JSON'       | 'hello'                                                                               | 400
        'that is null'           | 'null'                                                                                | 400
        'without an id'          | '{"type":"STATUS","answer":{"paymentId":"1","status":"ACSC"}}'                        | 400
        'without a payment'      | '{"messageId":"1","type":"STATUS","answer":{"status":"ACSC"}}'                        | 400
        'without a code'         | '{"messageId":"1","type":"STATUS","answer":{"paymentId":"1"}}'                        | 400
        'of an unknown type'     | '{"messageId":"1","type":"NEWS","answer":{"paymentId":"1","status":"ACSC"}}'          | 400
        'with a very long id'    | "{\"messageId\":\"${'1' * 256}\",\"type\":\"STATUS\",\"answer\":{\"paymentId\":\"1\",\"status\":\"ACSC\"}}".toString() | 400
        'with a line break in its id' | '{"messageId":"1","type":"STATUS","answer":{"paymentId":"1\\nx","status":"ACSC"}}' | 400
        'with a zero byte in its id'  | '{"messageId":"1\\u0000","type":"STATUS","answer":{"paymentId":"1","status":"ACSC"}}' | 400
        'with a currency that is empty' | '{"messageId":"1","type":"STATUS","answer":{"paymentId":"1","status":"ACSC","currency":""}}' | 400
        'with an amount that would fill the memory' | '{"messageId":"1","type":"STATUS","answer":{"paymentId":"1","status":"ACSC","amount":"1e999999999"}}' | 400
        'of more than 64 KB'     | ' ' * 65537                                                                           | 413
    }

    def "the log has the full error of a message that cannot be read"() {
        when:
        FictionalBank.post(app.messagePort(), 'hello')

        then:
        errors() == ['Refused a message']
        def logged = ThrowableProxyUtil.asString(log.list.find { it.formattedMessage == 'Refused a message' }.throwableProxy)
        logged.contains('InvalidMessageException: The message of the bank cannot be read, or has no id, payment or code')
        logged.contains("Unrecognized token 'hello'")
        logged.contains('BankMessageMapper')
    }

    def "the bank's answer to a cancellation request can come as a message"() {
        given:
        sentRequest()

        when:
        bank.payments[id] = [paymentId: id, status: 'RJCT', reasonCode: 'CUST']
        def answer = report(message('CANCELLATION', 'CNCL', [cancellationRequestId: named ? request().message_id : null]))

        then:
        answer == 200
        settled(1, 2)
        row().subMap('status', 'cancelled_by') == [status: 'CANCELLED', cancelled_by: 'CUSTOMER']
        request().subMap('status', 'answer') == [status: 'ACCEPTED', answer: 'CNCL']

        where:
        named << [true, false]
    }

    def "a status that was asked for before the bank accepted a cancellation does not cancel the payment"() {
        given:
        def open = new CountDownLatch(1)
        sentRequest()
        bank.onStatus(id, after(open, notFound()))
        timePasses(NOT_FOUND_COUNTS_AFTER)
        soon.eventually { assert bank.statusRequests(id).size() == 2 }

        when:
        report(message('CANCELLATION', 'CNCL'))
        open.countDown()

        then:
        settled(1, 3)
        row().status == 'IN_PROGRESS'
        request().status == 'ACCEPTED'
    }

    def "when the bank reports a payment that it said it never had, it gets one new cancellation request at once"() {
        given:
        inProgress()
        bank.onCancellation(id, *([says(200, [status: 'RJCR', reasonCode: 'NOOR'])] * 2))
        bank.onStatus(id, notFound())
        app.calls.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id).setAmount(money()).build())
        settled(1, 1)

        when: "it reports it twice"
        report(status('PDNG'))
        settled(1, 2)
        report(status('PDNG'))

        then:
        settled(1, 2)
        bank.cancellations(id)*.body*.cancellationRequestId.toUnique().size() == 2
        request().subMap('status', 'messages') == [status: 'REJECTED', messages: 2]
    }

    def "#reply to the first cancellation request, that comes after a second one is saved, does not count for the second"() {
        given:
        def open = new CountDownLatch(1)
        inProgress()
        bank.onCancellation(id, after(open, first), says(200, [status: 'CNCL']))
        app.calls.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id).setAmount(money()).build())
        soon.eventually { assert bank.cancellations(id).size() == 1 }

        when:
        report(message('CANCELLATION', 'RJCR', [reasonCode: 'NOOR']))
        report(status('PDNG'))
        bank.payments[id] = [paymentId: id, status: 'RJCT']
        open.countDown()

        then:
        settled(1, 1)
        bank.cancellations(id)*.body*.cancellationRequestId.toUnique().size() == 2
        row().status == 'CANCELLED'
        request().subMap('status', 'answer', 'messages') == [status: 'ACCEPTED', answer: 'CNCL', messages: 2]
        errors() == told.collect { "Payment $id is IN_PROGRESS, and the bank says $it".toString() }

        where:
        reply                    | first                                             | told
        'the same answer'        | says(200, [status: 'RJCR', reasonCode: 'NOOR']) | []
        'an answer that differs' | says(200, [status: 'CNCL'])                       | ['CNCL']
        'no answer'              | cutsTheConnection(false)                          | []
    }

    def "an answer to #what is saved, and changes nothing"() {
        given:
        sentRequest()
        jdbc.sql('UPDATE cancellation_requests SET messages = ? WHERE payment_id = ?').params(sent, id).update()
        def before = [row(), request()]

        expect:
        report(message('CANCELLATION', 'CNCL', [cancellationRequestId: named])) == 200
        [row(), request()] == before
        messages()*.code == ['CNCL']
        errors().empty

        where:
        what                                          | sent | named
        'an older request'                            | 2    | 'older'
        'one of two requests, without saying to which' | 2    | null
    }

    def "a second answer to a request that disagrees with the first changes nothing, and a person is told"() {
        given:
        sentRequest()
        bank.onStatus(id, *([says(200, [status: 'PDNG'])] * 3))
        report(message('CANCELLATION', 'RJCR', [reasonCode: 'LEGL']))
        settled(1, 2)

        when:
        report(message('CANCELLATION', later))

        then:
        request().subMap('status', 'answer') == [status: 'REJECTED', answer: 'RJCR']
        errors().size() == calls

        where:
        later  | calls
        'CNCL' | 1
        'RJCR' | 0
        'PDCR' | 0
    }

    def "money that comes back for a payment that is #before is listed until it is confirmed"() {
        given:
        bank.onSend(id, takes(before))
        app.calls.send(payment(id))
        settled(1, 0)
        if (before == 'ACSC') {
            soon.eventually { assert row().status == 'PAID' }
        }

        expect:
        report(message('RETURN', 'RTND', [reasonCode: 'AC04'])) == 200
        row().status == 'PAID'
        row().returned_at != null
        with(returns().first()) {
            amount == Money.newBuilder().setValue('10.500').setCurrency('USD').build()
            reasonCode == 'AC04'
            Math.abs(receivedAt.seconds - Instant.now().epochSecond) < 60
        }

        when: "it is confirmed twice"
        2.times { app.calls.confirmReturn(ConfirmReturnRequest.newBuilder().setPaymentId(id).build()) }

        then:
        returns().empty
        errors().empty

        where:
        before << ['ACSC', 'PDNG']
    }

    def "money that comes back twice is listed once, and a person is told"() {
        given:
        inProgress()

        expect:
        report(message('RETURN', 'RTND')) == 200
        report(message('RETURN', 'RTND')) == 200
        returns().size() == 1
        returns().first().reasonCode == ''
        errors() == ["Payment $id got its money back twice".toString()]
    }

    def "money that comes back for a payment that was not paid is not listed, and a person is told"() {
        given:
        bank.onSend(id, takes('RJCT'))
        app.calls.send(payment(id))
        soon.eventually { assert row().status == 'NOT_PAID' }

        expect:
        report(message('RETURN', 'RTND')) == 200
        returns().empty
        row().returned_at == null
        errors() == ["Payment $id is NOT_PAID, and the bank sends its money back".toString()]
    }

    def "a return that is not here cannot be confirmed"() {
        when:
        app.calls.confirmReturn(ConfirmReturnRequest.newBuilder().setPaymentId(id).build())

        then:
        def refused = thrown(StatusRuntimeException)
        refused.status.code == Status.Code.NOT_FOUND
    }

    def "the port for messages takes no gRPC calls, and that of the transfer apps no messages"() {
        expect:
        app.messagePort() != app.grpcPort()

        when:
        FictionalBank.report(app.grpcPort(), status('ACSC'))

        then:
        thrown(IOException)
    }

    private int send(Map message) {
        FictionalBank.report(app.messagePort(), message)
    }

    private int failures() {
        new ArrayList<>(log.list)*.formattedMessage.count { it ==~ /Could not process message \d+ of the bank. It is tried again/ }
    }

    /** Returns what the bank gets, once a message that was saved is processed too. */
    private int report(Map message) {
        def answer = send(message)
        soon.eventually {
            assert jdbc.sql('SELECT count(*) FROM bank_messages WHERE message_id = ? AND processed_at IS NULL').param(message.messageId).query(Integer).single() == 0
        }
        answer
    }

    private static <T> T whileLocked(String lock, Closure<T> work) {
        def database = BankDatabase.dataSource()
        new TransactionTemplate(new DataSourceTransactionManager(database)).execute {
            new JdbcTemplate(database).execute(lock)
            work()
        }
    }

    private Map status(String code, Map more = [:]) {
        message('STATUS', code, more)
    }

    private Map message(String type, String code, Map more = [:]) {
        [messageId: UUID.randomUUID().toString(), type: type, answer: [paymentId: id, amount: '10.50', currency: 'USD', status: code] + more]
    }

    private void inProgress() {
        bank.onSend(id, takes('PDNG'))
        app.calls.send(payment(id))
        settled(1, 0)
    }

    /** The bank has the cancellation request, and gave no answer to it. */
    private void sentRequest() {
        inProgress()
        bank.onCancellation(id, cutsTheConnection(false))
        app.calls.requestCancellation(RequestCancellationRequest.newBuilder().setPaymentId(id).setAmount(money()).build())
        settled(1, 1)
    }

    private static Money money() {
        Money.newBuilder().setValue('10.50').setCurrency('USD').build()
    }

    private void idle() {
        soon.eventually { assert app.worker().creditTransfers.freeCalls.availablePermits() == 200 }
    }

    private Map<String, Object> request() {
        jdbc.sql('SELECT * FROM cancellation_requests WHERE payment_id = ?').param(id).query().singleRow()
    }

    private List<Map<String, Object>> messages() {
        jdbc.sql('SELECT * FROM bank_messages WHERE payment_id = ? ORDER BY id').param(id).query().listOfRows()
    }

    private List<Return> returns() {
        app.calls.findReturns(FindReturnsRequest.getDefaultInstance()).returnsList.findAll { it.paymentId == id }
    }
}
