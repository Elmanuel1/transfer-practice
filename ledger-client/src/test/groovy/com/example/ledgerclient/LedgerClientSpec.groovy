package com.example.ledgerclient

import com.example.ledger.generated.*
import com.example.ledgerclient.exception.LedgerUnavailableException
import com.example.ledgerclient.models.accountbalance.AccountBalance
import com.example.ledgerclient.models.ledger.LedgerAnswer
import com.example.ledgerclient.models.ledger.LedgerEntry
import com.example.ledgerclient.models.ledger.LedgerRequest
import com.example.ledgerclient.models.ledger.Receiver
import com.example.transfers.models.bank.Bank
import com.google.protobuf.Timestamp
import io.grpc.Status
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.*

class LedgerClientSpec extends Specification {

    static final LedgerRequest BACK = new LedgerRequest.Return(false)

    @Shared
    @AutoCleanup
    FakeLedger instance = new FakeLedger()

    @Shared
    @AutoCleanup
    TestCaller ledger = TestCaller.of([instance.port], [instance.port])

    def setupSpec() {
        // The first call also loads classes and connects, and that can take longer than its deadline.
        ledger.record('tr_first', BACK)
        instance.answer = FindBalancesResponse.defaultInstance
        ledger.findBalances('acc_first')
    }

    def setup() {
        instance.received.clear()
        instance.failure = null
        instance.delay = Duration.ZERO
        instance.answer = answer(Outcome.OUTCOME_RECORDED)
    }

    def "#request reaches the ledger with all that it says"() {
        when:
        def answer = ledger.record('tr_1', request)

        then:
        answer == new LedgerAnswer.Recorded()
        instance.received == [RecordRequest.newBuilder().setProduct('TRANSFER').setClientId('tr_1').tap { message ->
            expected.call(message)
        }.build()]

        where:
        request                                                                                                           | expected
        new LedgerRequest.Pay('acc_a', 100.00, 1.00, USD, 'acc_b', 92.00, EUR)                                             | { it.pay = Pay.newBuilder().setSenderAccountId('acc_a').setSentAmount('100.00').setFee('1.00').setSenderCurrency('USD').setReceiverAccountId('acc_b').setReceivedAmount('92.00').setReceiverCurrency('EUR').build() }
        new LedgerRequest.Send('acc_a', 1E+3, 1.00, USD, new Receiver.Customer('acc_b'), EUR, null)                        | { it.send = Send.newBuilder().setSenderAccountId('acc_a').setSentAmount('1000').setFee('1.00').setSenderCurrency('USD').setReceiverAccountId('acc_b').setReceiverCurrency('EUR').build() }
        new LedgerRequest.Send('acc_a', 100.00, 1.00, USD, new Receiver.Outside('Ada', 'DEUTDEFF', 'DE89'), EUR, Bank.NORTH) | { it.send = Send.newBuilder().setSenderAccountId('acc_a').setSentAmount('100.00').setFee('1.00').setSenderCurrency('USD').setReceiverOutside(OutsideAccount.newBuilder().setName('Ada').setBank('DEUTDEFF').setAccountNumber('DE89')).setReceiverCurrency('EUR').setPayingBank('NORTH').build() }
        new LedgerRequest.Deliver(92.00, EUR, Bank.PARTNER)                                                                | { it.deliver = Deliver.newBuilder().setReceivedAmount('92.00').setReceiverCurrency('EUR').setPaidByBank('PARTNER').build() }
        new LedgerRequest.Deliver(92.00, EUR, null)                                                                        | { it.deliver = Deliver.newBuilder().setReceivedAmount('92.00').setReceiverCurrency('EUR').build() }
        new LedgerRequest.Return(true)                                                                                     | { it.return = Return.newBuilder().setAfterDeliver(true).build() }
        BACK                                                                                                               | { it.return = Return.defaultInstance }
    }

    def "#outcome with #reason is #expected"() {
        given:
        instance.answer = answer(outcome, reason)

        expect:
        ledger.record('tr_1', BACK) == expected

        where:
        outcome                     | reason                            | expected
        Outcome.OUTCOME_RECORDED    | Reason.REASON_UNSPECIFIED         | new LedgerAnswer.Recorded()
        Outcome.OUTCOME_REFUSED     | Reason.REASON_INSUFFICIENT_FUNDS  | new LedgerAnswer.Refused(LedgerAnswer.Reason.INSUFFICIENT_FUNDS)
        Outcome.OUTCOME_REFUSED     | Reason.REASON_CLOSED              | new LedgerAnswer.Refused(LedgerAnswer.Reason.CLOSED)
        Outcome.OUTCOME_REFUSED     | Reason.REASON_UNSPECIFIED         | new LedgerAnswer.Error('refused with REASON_UNSPECIFIED')
        Outcome.OUTCOME_ERROR       | Reason.REASON_DIFFERENT_AMOUNTS   | new LedgerAnswer.Error('REASON_DIFFERENT_AMOUNTS')
        Outcome.OUTCOME_UNSPECIFIED | Reason.REASON_UNSPECIFIED         | new LedgerAnswer.NoAnswer('OUTCOME_UNSPECIFIED')
        Outcome.OUTCOME_MISSING     | Reason.REASON_UNSPECIFIED         | new LedgerAnswer.NoAnswer('OUTCOME_MISSING')
    }

    def "an outcome and a reason of a newer ledger are not taken for an answer that we know"() {
        when:
        instance.answer = RecordResponse.newBuilder().setAnswer(Answer.newBuilder().setOutcomeValue(99)).build()

        then:
        ledger.record('tr_1', BACK) == new LedgerAnswer.NoAnswer('UNRECOGNIZED')

        when:
        instance.answer = RecordResponse.newBuilder().setAnswer(Answer.newBuilder().setOutcome(Outcome.OUTCOME_REFUSED).setReasonValue(99)).build()

        then:
        ledger.record('tr_1', BACK) == new LedgerAnswer.Error('refused with UNRECOGNIZED')
    }

    def "a ledger that is too slow gives no answer, and the same request can still get one"() {
        given:
        instance.delay = Duration.ofMillis(600)

        when:
        def started = System.nanoTime()
        def answer = ledger.record('tr_slow', BACK)

        then:
        answer == new LedgerAnswer.NoAnswer('DEADLINE_EXCEEDED')
        Duration.ofNanos(System.nanoTime() - started) < Duration.ofMillis(500)

        when: "it does the work after the caller went away"
        sleep(600)
        instance.delay = Duration.ZERO

        then:
        ledger.record('tr_slow', BACK) == new LedgerAnswer.Recorded()
        instance.received*.clientId == ['tr_slow', 'tr_slow']
    }

    def "a call that fails is made once"() {
        given:
        instance.failure = Status.UNAVAILABLE

        expect:
        ledger.record('tr_1', BACK) == new LedgerAnswer.NoAnswer('UNAVAILABLE')
        instance.received.size() == 1
    }

    def "balances come with the posted amount only when it is asked for"() {
        given:
        instance.answer = FindBalancesResponse.newBuilder().addBalances(balance).build()

        expect:
        ledger."$read"('acc_a') == [new AccountBalance(USD, 899.00, posted)]
        instance.received == [FindBalancesRequest.newBuilder().setAccountId('acc_a').setWithPostedAmount(asked).build()]

        where:
        read                     | asked | balance                                                                                             | posted
        'findBalances'           | false | Balance.newBuilder().setCurrency('USD').setAmount('899.00').build()                          | Optional.empty()
        'findBalancesWithPosted' | true  | Balance.newBuilder().setCurrency('USD').setAmount('899.00').setPostedAmount('1000.00').build() | Optional.of(1000.00)
    }

    def "a debit is negative and a credit positive"() {
        given:
        def time = Instant.parse('2026-01-04T10:00:00.123456Z')
        def stamp = Timestamp.newBuilder().setSeconds(time.epochSecond).setNanos(time.nano)
        instance.answer = FindEntriesResponse.newBuilder()
                .addEntries(Entry.newBuilder().setId(8).setClientId('tr_2').setTime(stamp).setDescription('Received').setCredit('5.00').setCurrency('USD'))
                .addEntries(Entry.newBuilder().setId(7).setClientId('tr_1').setTime(stamp).setDescription('Fee').setDebit('1.00').setCurrency('USD'))
                .build()

        expect:
        ledger.findEntries('acc_a', 9) == [
                new LedgerEntry(8, 'tr_2', time, 'Received', 5.00, USD),
                new LedgerEntry(7, 'tr_1', time, 'Fee', -1.00, USD)]
        instance.received == [FindEntriesRequest.newBuilder().setAccountId('acc_a').setBeforeId(9).build()]
    }

    def "a read waits longer than a payment, and then fails"() {
        given:
        instance.answer = FindBalancesResponse.defaultInstance

        when:
        instance.delay = Duration.ofMillis(400)

        then:
        ledger.findBalances('acc_a') == []

        when:
        instance.delay = Duration.ofMillis(1300)
        ledger.findBalances('acc_a')

        then:
        thrown(LedgerUnavailableException)
    }

    def "without any ledger, a payment gets no answer at once, and a read fails"() {
        given:
        def nobody = new ServerSocket(0).withCloseable { it.localPort }
        def alone = TestCaller.of([nobody], [nobody])

        expect:
        alone.record('tr_1', BACK) == new LedgerAnswer.NoAnswer('UNAVAILABLE')

        when:
        alone.findEntries('acc_a', 0)

        then:
        thrown(LedgerUnavailableException)

        cleanup:
        alone.close()
    }

    def "an app that calls the ledger does not start without the address of #missing"() {
        when:
        new TestCaller("--ledger.client.$given=dns:///localhost:1".toString())

        then:
        def refused = thrown(Exception)
        refused.message.contains("ledger.client.$missing")

        where:
        given           | missing
        'reader-target' | 'writer-target'
        'writer-target' | 'reader-target'
    }

    private static RecordResponse answer(Outcome outcome, Reason reason = Reason.REASON_UNSPECIFIED) {
        RecordResponse.newBuilder().setAnswer(Answer.newBuilder().setOutcome(outcome).setReason(reason)).build()
    }
}
