package com.example.ledger

import ch.qos.logback.classic.Level
import com.example.ledger.generated.Outcome
import spock.lang.AutoCleanup
import spock.util.concurrent.PollingConditions

class ResultLogSpec extends LedgerSpecification {

    def soon = new PollingConditions(timeout: 5)

    @AutoCleanup
    LogCapture log

    // Not where it is declared: an app that starts resets the log, and this would be lost.
    def setup() {
        log = new LogCapture()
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
        wrong.sendBuilder.sentAmount = '1.234'

        when:
        def answer = send(wrong.build())

        then:
        answer.outcome == Outcome.OUTCOME_ERROR
        soon.eventually { assert log.about(transfer).size() == 1 }
        with(log.about(transfer).first()) {
            level == Level.WARN
            throwableProxy.message.contains('AMOUNT')
            throwableProxy.cause.message.contains('1.234')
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

    def "a value in the wrong field is not in the log: #field"() {
        given:
        def wrong = request(send: money(newAccount(USD: 100), BOB_OUTSIDE, 40)).toBuilder()
        change(wrong)

        when:
        def answer = send(wrong.build())

        then:
        answer.outcome == Outcome.OUTCOME_ERROR
        soon.eventually { assert log.about(transfer).size() == 1 }
        with(log.about(transfer).first().throwableProxy.message) {
            contains(field)
            !contains('Bob Smith')
        }

        where:
        field      | change
        'sent_amount' | { it.sendBuilder.sentAmount = 'Bob Smith' }
        'sender_currency' | { it.sendBuilder.senderCurrency = 'Bob Smith' }
        'product' | { it.product = 'Bob Smith' }
        'paying_bank' | { it.sendBuilder.setReceiverAccountId('any').payingBank = 'Bob Smith' }
    }

    def "an account number in the place of an account id is not in the log"() {
        given:
        def wrong = request(send: money('0123456789', BOB_OUTSIDE, 40))

        when:
        def answer = send(wrong)

        then:
        answer.outcome == Outcome.OUTCOME_ERROR
        soon.eventually { assert log.about(transfer).size() == 1 }
        !log.about(transfer).first().throwableProxy.message.contains('0123456789')
    }
}
