package com.example.ledgerreader

import com.example.ledger.generated.Entry
import com.example.ledger.generated.Party
import com.example.ledger.generated.Return
import io.grpc.Status
import io.grpc.StatusRuntimeException

import java.time.Duration
import java.time.Instant

class FindEntriesSpec extends ReaderSpecification {

    def "shows what happened to the money, newest first"() {
        given:
        def alice = newAccount([USD: 100], 'Alice')
        def carol = newAccount([EUR: 0], 'Carol')
        def paid = "${transfer}_paid".toString()

        when:
        ledger.record(transfer, send: toBob(alice, 40, 1))
        ledger.record(transfer, return: Return.defaultInstance)
        ledger.record(paid, pay: payment(alice, carol, 20, 0, 15, 'EUR'))

        then:
        entries(alice).collect { [it.clientId, it.description, it.debit, it.credit, it.currency, it.other.name] } == [
                [paid, 'Sent', '20.00', '', 'USD', 'Carol'],
                [transfer, 'Returned', '', '40.00', 'USD', 'Bob'],
                [transfer, 'Fee returned', '', '1.00', 'USD', ''],
                [transfer, 'Fee', '1.00', '', 'USD', ''],
                [transfer, 'Sent', '40.00', '', 'USD', 'Bob']]
        with(entries(alice).last()) {
            sideCase == Entry.SideCase.DEBIT
            product == 'TRANSFER'
            other == Party.newBuilder().setName('Bob').setBank('Bobs bank').setAccountNumber('0123456789').build()
            Duration.between(Instant.ofEpochSecond(time.seconds, time.nanos), Instant.now()).abs() < Duration.ofMinutes(1)
        }

        and:
        entries(carol).collect { [it.description, it.sideCase, it.credit, it.currency, it.other.name] } ==
                [['Received', Entry.SideCase.CREDIT, '15.00', 'EUR', 'Alice']]
    }

    def "an account without entries, or that is unknown, has an empty page"() {
        expect:
        entries(newAccount(USD: 100)) == []
        entries('acc_unknown') == []
    }

    def "1,001 entries come in three pages, each one once, also when a payment arrives in between"() {
        given:
        def alice = newAccount(USD: 100)
        addDelivered(alice, 1001)

        when:
        def first = entries(alice)
        ledger.record(transfer, send: toBob(alice, 40))
        def second = entries(alice, first.last().id)
        def third = entries(alice, second.last().id)
        def all = first + second + third

        then:
        [first, second, third]*.size() == [500, 500, 1]
        entries(alice, third.last().id) == []
        all*.clientId == (1001..1).collect { "${alice}_$it".toString() }
        entries(alice).first().clientId == transfer
    }

    def "an id below zero is refused"() {
        when:
        entries('acc_1', -1)

        then:
        def refused = thrown(StatusRuntimeException)
        refused.status.code == Status.Code.INVALID_ARGUMENT
    }
}
