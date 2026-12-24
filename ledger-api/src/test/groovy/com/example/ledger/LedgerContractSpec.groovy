package com.example.ledger

import com.example.ledger.generated.*
import com.example.transfers.models.currency.Currency
import spock.lang.Specification

class LedgerContractSpec extends Specification {

    def "an amount of #amount #currency keeps its value and decimals through the contract"() {
        given:
        def exact = currency.exact(new BigDecimal(amount))
        def payment = Payment.newBuilder().setSentAmount(exact.toPlainString()).build()

        when:
        def received = Payment.parseFrom(payment.toByteArray())

        then:
        new BigDecimal(received.sentAmount) == exact
        new BigDecimal(received.sentAmount).scale() == exact.scale()

        where:
        [currency, amount] << [Currency.values().toList(), ['0', '1', '300', '9999999999999999']].combinations()
    }

    def "the smallest amount of #currency keeps its decimals"() {
        given:
        def balance = Balance.newBuilder().setCurrency(currency.name()).setPosted(amount).build()

        when:
        def received = Balance.parseFrom(balance.toByteArray())

        then:
        currency.exact(new BigDecimal(received.posted)).toPlainString() == amount

        where:
        currency     | amount
        Currency.CAD | '-0.01'
        Currency.EUR | '0.10'
        Currency.JPY | '1'
        Currency.KWD | '0.001'
        Currency.USD | '10.50'
    }

    def "a request without anything to do can be told from every real one"() {
        expect:
        RecordRequest.newBuilder().setTransferId('7').build().requestCase == RecordRequest.RequestCase.REQUEST_NOT_SET
        RecordRequest.newBuilder().setTransferId('7').setPost(Post.getDefaultInstance()).build().requestCase == RecordRequest.RequestCase.POST
    }

    def "an outcome that this version does not know, or that is missing, can be told from every real one"() {
        when:
        def received = Answer.parseFrom(Answer.newBuilder().setOutcomeValue(99).build().toByteArray())

        then:
        received.outcome == Outcome.UNRECOGNIZED
        RecordResponse.getDefaultInstance().answer.outcome == Outcome.OUTCOME_UNSPECIFIED
    }
}
