package com.example.bankproxy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.bank.generated.CancelledBy
import com.example.bank.generated.Payment
import com.example.bank.generated.PaymentStatus
import io.grpc.Status
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired

import javax.sql.DataSource
import java.util.concurrent.CompletableFuture

class SendSpec extends ProxySpecification {

    @Autowired
    DataSource connections

    ListAppender<ILoggingEvent> log = new ListAppender<>()
    Logger root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger

    def setup() {
        log.start()
        root.addAppender(log)
    }

    def cleanup() {
        root.detachAppender(log)
    }

    def "a payment is saved with everything the bank needs, and is due to be sent"() {
        when:
        def answer = send(payment())

        then:
        answer == Payment.newBuilder().setPaymentId(id).setStatus(PaymentStatus.PAYMENT_STATUS_PENDING).build()

        and:
        def row = jdbc.sql('SELECT * FROM payments WHERE id = ?').param(id).query().singleRow()
        row.subMap('amount', 'currency', 'status', 'sends', 'next_call', 'message') ==
                [amount: 10.500, currency: 'USD', status: 'PENDING', sends: 0, next_call: 'SEND', message: 'Rent of May']
        row.findAll { it.key.startsWith('sender_') }.values().toList() ==
                ['acc_1', 'Alice Sender', '1 Main Street', '100001', 'Lagos', 'NG']
        row.findAll { it.key.startsWith('receiver_') }.values().toList() == ['Bob Receiver', 'ABCDUS33', '0123456789']
        row.next_call_at == row.created_at

        and: "the log has one line about it, without a name or an account number"
        // The connection pool writes lines too, when this is the first test that needs the database.
        log.list.findAll { it.level.isGreaterOrEqual(Level.INFO) && it.loggerName.startsWith('com.example.') }*.formattedMessage == ["Payment $id of 10.50 USD is saved".toString()]
        !log.list.any { event -> ['Alice', 'Main Street', 'Bob', '0123456789', 'Rent'].any { event.formattedMessage.contains(it) } }
    }

    def "a payment can come #how message"() {
        expect:
        send(payment().setMessage(message)).status == PaymentStatus.PAYMENT_STATUS_PENDING
        row().message == saved

        where:
        how                   | message         | saved
        'without a'           | ''              | null
        'with only spaces as' | '  '            | '  '
        'with the longest'    | '\uD83D\uDCB6' * 140 | '\uD83D\uDCB6' * 140
    }

    def "the same payment again changes nothing, also when #what"() {
        given:
        send(payment())
        def before = row()

        when:
        def answer = send(repeat(payment()))

        then:
        answer.status == PaymentStatus.PAYMENT_STATUS_PENDING
        row() == before

        where:
        what                             | repeat
        'nothing is different'           | { it }
        'the amount has more zeros'      | { it.tap { amountBuilder.value = '10.500' } }
        'the sender has moved'           | { it.tap { senderBuilder.town = 'Abuja' } }
        'the message is another one'     | { it.setMessage('Rent of June') }
    }

    def "the same id with another #what is an error, and changes nothing"() {
        given:
        send(payment())
        def before = row()

        when:
        def refused = failure { send(repeat(payment())) }

        then:
        refused.code == Status.Code.ALREADY_EXISTS
        refused.description == "Payment $id is saved with another amount, currency or receiver"
        row() == before
        log.list.findAll { it.level == Level.ERROR }*.formattedMessage == ["Refused a repeat: $refused.description".toString()]

        where:
        what             | repeat
        'amount'         | { it.tap { amountBuilder.value = '10.51' } }
        'currency'       | { it.tap { amountBuilder.currency = 'EUR' } }
        'receiver'       | { it.tap { receiverBuilder.name = 'Eve' } }
        'bank'           | { it.tap { receiverBuilder.bank = 'ABCDUS33XXX' } }
        'account number' | { it.tap { receiverBuilder.accountNumber = '1' } }
    }

    def "many calls with one payment at the same moment save it once"() {
        when:
        def answers = (1..20).collect { CompletableFuture.supplyAsync({ send(payment()) }, { Thread.startVirtualThread(it) }) }*.get()

        then:
        answers.every { it.status == PaymentStatus.PAYMENT_STATUS_PENDING }
        jdbc.sql('SELECT count(*) FROM payments WHERE id = ?').param(id).query(Integer).single() == 1
        log.list.count { it.formattedMessage == "Payment $id of 10.50 USD is saved" } == 1
    }

    def "a repeat for a payment that the bank has already answered gets that answer"() {
        given:
        insertPayment(amount: 10.5, receiver_name: 'Bob Receiver', receiver_account_number: '0123456789', status: 'NOT_PAID',
                reason_code: 'AC04', sends: 1, first_sent_at: '2026-12-01T10:00:00Z', last_sent_at: '2026-12-01T10:00:00Z')

        when:
        def answer = send(payment())

        then:
        answer.status == PaymentStatus.PAYMENT_STATUS_NOT_PAID
        answer.reasonCode == 'AC04'
        answer.cancelledBy == CancelledBy.CANCELLED_BY_UNSPECIFIED
    }

    def "an amount that its currency does not have is refused"() {
        when:
        def refused = failure { send(payment().tap { amountBuilder.value = '1.005' }) }

        then:
        refused.code == Status.Code.INVALID_ARGUMENT
        refused.description.contains('1.005')
    }

    def "a payment with a wrong #field is refused, and the value is in no log"() {
        when:
        def refused = failure { send(change(payment())) }

        then:
        refused.code == Status.Code.INVALID_ARGUMENT
        refused.description.startsWith("The request is not valid: $field ")
        !refused.description.contains('wrong-')
        jdbc.sql('SELECT count(*) FROM payments WHERE id = ?').param(id).query(Integer).single() == 0
        !log.list.any { it.formattedMessage.contains('wrong-') }

        where:
        field                     | change
        'payment_id'              | { it.setPaymentId('') }
        'payment_id'              | { it.setPaymentId('wrong-id with spaces') }
        'payment_id'              | { it.setPaymentId('x' * 65) }
        'amount.value'            | { it.clearAmount().tap { amountBuilder.currency = 'USD' } }
        'amount.value'            | { it.tap { amountBuilder.value = '0' } }
        'amount.value'            | { it.tap { amountBuilder.value = '-1' } }
        'amount.value'            | { it.tap { amountBuilder.value = '1E+9' } }
        'amount.value'            | { it.tap { amountBuilder.value = '12345678901234567' } }
        'amount.currency'         | { it.tap { amountBuilder.currency = 'XXX' } }
        'sender.account_id'       | { it.tap { senderBuilder.accountId = '' } }
        'sender.name'             | { it.tap { senderBuilder.name = ' ' } }
        'sender.street'           | { it.tap { senderBuilder.street = 'wrong-' * 30 } }
        'sender.postcode'         | { it.tap { senderBuilder.postcode = '1' * 17 } }
        'sender.town'             | { it.tap { senderBuilder.town = 'a\0' } }
        'sender.country'          | { it.tap { senderBuilder.country = 'wrong-country' } }
        'receiver.name'           | { it.tap { receiverBuilder.name = '' } }
        'receiver.bank'           | { it.tap { receiverBuilder.bank = 'wrong-bank' } }
        'receiver.account_number' | { it.tap { receiverBuilder.accountNumber = 'wrong-number' } }
        'message'                 | { it.setMessage('wrong-' * 30) }
    }

    def "an amount of #amount #currency is kept as it is"() {
        when:
        send(payment(amount, currency))

        then:
        jdbc.sql('SELECT amount FROM payments WHERE id = ?').param(id).query(BigDecimal).single() == new BigDecimal(amount)
        send(payment(amount, currency)).status == PaymentStatus.PAYMENT_STATUS_PENDING

        where:
        amount             | currency
        '1'                | 'JPY'
        '0.001'            | 'KWD'
        '9999999999999999' | 'USD'
    }

    def "each connection waits for a standby and has its time limits, whatever the defaults of the database are"() {
        expect:
        connections.connection.withCloseable { connection ->
            ['synchronous_commit', 'client_min_messages', 'lock_timeout', 'statement_timeout', 'idle_in_transaction_session_timeout'].collect { setting ->
                connection.createStatement().executeQuery("SHOW $setting").with { next(); getString(1) }
            }
        } == ['on', 'warning', '2s', '4s', '5s']
    }

    private Map<String, Object> row() {
        jdbc.sql('SELECT * FROM payments WHERE id = ?').param(id).query().singleRow()
    }
}
