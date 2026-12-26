package com.example.ledger

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.example.ledger.generated.Outcome
import spock.lang.AutoCleanup
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AnswerLogSpec extends LedgerSpecification {

    def soon = new PollingConditions(timeout: 5)

    @AutoCleanup
    LogLines log

    // Not where it is declared: an app that starts resets the log, and this would be lost.
    def setup() {
        log = new LogLines()
    }

    def "each answer has one line with the id of the transfer, also a repeat"() {
        given:
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, amount))

        when:
        2.times { send(request) }

        then:
        soon.eventually { assert log.about(transfer)*.formattedMessage == [line(transfer)] * 2 }
        log.about(transfer).every { it.level == Level.INFO }
        !log.all.any { it.formattedMessage.contains('Bob') || it.formattedMessage.contains(BOB_OUTSIDE.accountNumber) }

        where:
        amount | line
        40     | { "Recorded SEND of $it".toString() }
        400    | { "Refused SEND of $it, because of INSUFFICIENT_FUNDS".toString() }
    }

    def "a wrong request is a warning, with its message and stack trace"() {
        given:
        def alice = newAccount(USD: 100)
        def wrong = request(send: money(alice, BOB_OUTSIDE, 40)).toBuilder()
        wrong.sendBuilder.sentAmount = '1.23456'

        when:
        def answer = send(wrong.build())

        then:
        answer.outcome == Outcome.OUTCOME_ERROR
        soon.eventually { assert log.about(transfer).size() == 1 }
        with(log.about(transfer).first()) {
            level == Level.WARN
            throwableProxy.message.contains("AMOUNT '1.23456'")
            throwableProxy.stackTraceElementProxyArray.length > 0
        }
    }

    def "an id that is not one is not in the log"() {
        when:
        def answer = send(request(return: com.example.ledger.generated.Return.defaultInstance).toBuilder().setClientId('bob@example.com').build())

        then:
        answer.outcome == Outcome.OUTCOME_ERROR
        soon.eventually { assert log.about('not shown').size() == 1 }
        !log.all.any { it.formattedMessage.contains('bob@') || it.throwableProxy?.message?.contains('bob@') }
    }

    def "a console that hangs does not stop the saving"() {
        given:
        def console = new CountDownLatch(1)
        def slow = new LogLines({ ILoggingEvent line -> console.await(20, TimeUnit.SECONDS) })
        def alice = newAccount(USD: 100)

        expect:
        (1..5).every {
            def request = request(send: money(alice, BOB_OUTSIDE, 1)).toBuilder().setClientId("${transfer}_$it").build()
            ledger.withDeadlineAfter(5, TimeUnit.SECONDS).record(request).answer.outcome == Outcome.OUTCOME_RECORDED
        }
        slow.all.empty
        balance(alice) == 95

        cleanup:
        console.countDown()
        slow?.close()
    }
}
