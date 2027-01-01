package com.example.fictionalbankproxy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import com.example.bank.generated.Money
import com.example.bank.generated.Receiver
import com.example.bank.generated.RequestCancellationRequest
import com.example.bank.generated.SendRequest
import com.example.bank.generated.Sender
import com.example.bankproxy.BankDatabase
import com.example.fictionalbank.FictionalBank
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

abstract class FictionalBankSpecification extends Specification {

    @Shared
    @AutoCleanup
    FictionalBank bank = new FictionalBank()

    // A superuser, and not the user of the app.
    @Shared
    JdbcClient jdbc = JdbcClient.create(BankDatabase.dataSource())

    /** A send can reach the bank for 7 seconds here: 5 until it starts, and the two limits of the call. Then the 3 minutes begin. */
    static final String NOT_FOUND_COUNTS_AFTER = '3 minutes 7 seconds'

    static final List<String> PRIVATE = ['Alice', 'Main Street', '100001', 'Bob', '0123456789', 'Rent of', FictionalBank.KEY, FictionalBank.WEBHOOK_KEY]

    PollingConditions soon = new PollingConditions(timeout: 5, delay: 0.02)
    ListAppender<ILoggingEvent> log = new ListAppender<>()
    ListAppender<ILoggingEvent> everyLog = new ListAppender<>()
    Logger root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
    Logger proxyLog = LoggerFactory.getLogger('com.example') as Logger
    String id = UUID.randomUUID()

    def setup() {
        log.start()
        proxyLog.addAppender(log)
        everyLog.start()
        root.addAppender(everyLog)
    }

    def cleanup() {
        proxyLog.detachAppender(log)
        root.detachAppender(everyLog)
        // Holds for the libraries too. Only the error of a text of the bank that cannot be read may quote it, and no test has private data in one.
        def lines = new ArrayList<>(everyLog.list).collect { "$it.formattedMessage $it.keyValuePairs ${it.throwableProxy ? ThrowableProxyUtil.asString(it.throwableProxy) : ''}" }
        assert !lines.any { line -> PRIVATE.any { line.contains(it) } }
    }

    static SendRequest payment(String id) {
        SendRequest.newBuilder().setPaymentId(id)
                .setAmount(Money.newBuilder().setValue('10.50').setCurrency('USD'))
                .setSender(Sender.newBuilder().setAccountId('acc_1').setName('Alice Sender').setStreet('1 Main Street')
                        .setPostcode('100001').setTown('Lagos').setCountry('NG'))
                .setReceiver(Receiver.newBuilder().setName('Bob Receiver').setBank('ABCDUS33').setAccountNumber('0123456789'))
                .setMessage('Rent of May').build()
    }

    RequestCancellationRequest cancellation(String amount = '10.50', String paymentId = id) {
        RequestCancellationRequest.newBuilder().setPaymentId(paymentId).setAmount(Money.newBuilder().setValue(amount).setCurrency('USD')).build()
    }

    Map<String, Object> row(String paymentId = id) {
        jdbc.sql('SELECT * FROM payments WHERE id = ?').param(paymentId).query().singleRow()
    }

    /** One whose send is not due yet, so no instance takes it before the cancellation comes. */
    void saveUnsent(String paymentId = id) {
        jdbc.sql("""
                INSERT INTO payments (id, amount, currency, sender_account_id, sender_name, sender_street, sender_postcode, sender_town, sender_country,
                    receiver_name, receiver_bank, receiver_account_number, message, status, next_call, next_call_at)
                VALUES (?, 10.50, 'USD', 'acc_1', 'Alice Sender', '1 Main Street', '100001', 'Lagos', 'NG', 'Bob Receiver', 'ABCDUS33', '0123456789',
                    'Rent of May', 'PENDING', 'SEND', now() + INTERVAL '1 hour')""").param(paymentId).update()
    }

    /** One that was sent once. The bank said so long ago, and so long after the send, that it does not have it. */
    void saveRepeat(String notFoundFor, String paymentId = id, String notFoundAfter = '20 minutes') {
        jdbc.sql("""
                INSERT INTO payments (id, amount, currency, sender_account_id, sender_name, sender_street, sender_postcode, sender_town, sender_country,
                    receiver_name, receiver_bank, receiver_account_number, message, status, sends, first_sent_at, last_sent_at, next_call, next_call_at)
                SELECT ?, 10.50, 'USD', 'acc_1', 'Alice Sender', '1 Main Street', '100001', 'Lagos', 'NG', 'Bob Receiver', 'ABCDUS33', '0123456789',
                    'Rent of May', 'IN_PROGRESS', 1, sent_at, sent_at, 'SEND', due_at
                FROM (SELECT due_at, due_at - CAST(? AS INTERVAL) AS sent_at FROM (SELECT now() - CAST(? AS INTERVAL) AS due_at) due) time""").params(paymentId, notFoundAfter, notFoundFor).update()
    }

    /** Makes all of them due in one moment, so an instance finds more than it can take. */
    void sendIsDue(List<String> paymentIds) {
        jdbc.sql('UPDATE payments SET next_call_at = now() WHERE id = ANY (?)').param(paymentIds as String[]).update()
    }

    /** Moves all times of the payment back, as if so much time had passed. */
    void timePasses(String time, String paymentId = id) {
        jdbc.sql("""
                WITH request AS (
                    UPDATE cancellation_requests
                    SET requested_at = requested_at - time.passed, sent_at = sent_at - time.passed, decided_at = decided_at - time.passed
                    FROM (SELECT CAST(? AS INTERVAL) AS passed) time
                    WHERE payment_id = ?)
                UPDATE payments
                SET first_sent_at = first_sent_at - time.passed, last_sent_at = last_sent_at - time.passed,
                    next_call_at = next_call_at - time.passed, claimed_until = claimed_until - time.passed
                FROM (SELECT CAST(? AS INTERVAL) AS passed) time
                WHERE id = ?""").params(time, paymentId, time, paymentId).update()
    }

    /** Waits until no instance works on the payment, after the bank got so many sends and status requests for it. */
    void settled(int sends, int statusRequests) {
        soon.eventually {
            assert bank.sends(id).size() == sends
            assert bank.statusRequests(id).size() == statusRequests
            assert row().claimed_until == null
        }
    }

    static <T> T whileLocked(String lock, Closure<T> work) {
        def database = BankDatabase.dataSource()
        new TransactionTemplate(new DataSourceTransactionManager(database)).execute {
            new JdbcTemplate(database).execute(lock)
            work()
        }
    }

    List<String> errors() {
        ProxyApp.awaitIdle()
        new ArrayList<>(log.list).findAll { it.level == Level.ERROR }*.formattedMessage
    }
}
