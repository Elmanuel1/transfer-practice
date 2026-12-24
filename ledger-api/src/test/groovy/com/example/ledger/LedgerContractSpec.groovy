package com.example.ledger

import com.example.ledger.generated.*
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.ledger.LedgerTransactionKind
import spock.lang.Specification

class LedgerContractSpec extends Specification {

    def "an amount of #amount #currency keeps its value and decimals through the contract"() {
        given:
        def exact = currency.exact(new BigDecimal(amount))
        def entry = Entry.newBuilder().setAccountId('acc').setAmount(exact.toPlainString()).build()

        when:
        def received = Entry.parseFrom(entry.toByteArray())

        then:
        new BigDecimal(received.amount) == exact
        new BigDecimal(received.amount).scale() == exact.scale()

        where:
        [currency, amount] << [Currency.values().toList(), ['0', '1', '-300', '9999999999999999']].combinations()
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

    def "the contract has every kind of ledger transaction"() {
        expect:
        Kind.values()*.name() - ['UNRECOGNIZED', 'KIND_UNSPECIFIED'] == LedgerTransactionKind.values().collect { "KIND_$it".toString() }
    }

    def "a transaction without a parent can be told from one with an empty id"() {
        expect:
        !Transaction.newBuilder().setId('7:HOLD').build().hasParentLedgerTransactionId()
        Transaction.newBuilder().setId('7:POST').setParentLedgerTransactionId('7:HOLD').build().hasParentLedgerTransactionId()
    }

    def "an outcome that this version does not know, or that is missing, can be told from every real one"() {
        when:
        def received = Answer.parseFrom(Answer.newBuilder().setOutcomeValue(99).build().toByteArray())

        then:
        received.outcome == Outcome.UNRECOGNIZED
        RecordResponse.getDefaultInstance().answer.outcome == Outcome.OUTCOME_UNSPECIFIED
    }
}
