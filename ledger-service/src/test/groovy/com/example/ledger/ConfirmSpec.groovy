package com.example.ledger

import ch.qos.logback.classic.Level
import com.example.ledger.generated.*
import spock.lang.Timeout
import spock.util.concurrent.PollingConditions

/** A caller that got no answer asks what the ledger has. */
@Timeout(60)
class ConfirmSpec extends LedgerSpecification {

    static final Answer RECORDED = answer(Outcome.OUTCOME_RECORDED)
    static final Answer MISSING = answer(Outcome.OUTCOME_MISSING)
    static final Answer CLOSED = answer(Outcome.OUTCOME_REFUSED, Reason.REASON_CLOSED)
    static final Answer NO_MONEY = answer(Outcome.OUTCOME_REFUSED, Reason.REASON_INSUFFICIENT_FUNDS)
    static final Answer DIFFERENT = answer(Outcome.OUTCOME_ERROR, Reason.REASON_DIFFERENT_AMOUNTS)
    static final Answer INVALID = answer(Outcome.OUTCOME_ERROR, Reason.REASON_INVALID_REQUEST)

    def cleanup() {
        booksAreRight()
    }

    def "a request is missing until it is recorded, and asking twice changes nothing"() {
        given:
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40, 1))

        expect:
        [look(request), look(request)] == [MISSING, MISSING]
        recorded() == []
        refusals() == 0

        when:
        send(request)

        then:
        [look(request), look(request), close(request)] == [RECORDED, RECORDED, RECORDED]
        balance(alice) == 59
        recorded().size() == 2
        refusals() == 0
    }

    def "each later request is missing until it is recorded: #later"() {
        given:
        def alice = newAccount(USD: 100)
        def asked = request(later)
        record(send: money(alice, BOB_OUTSIDE, 40, 1))
        before.each { record(it) }

        expect:
        look(asked) == MISSING

        when:
        send(asked)

        then:
        look(asked) == RECORDED

        where:
        before                      | later
        []                          | [deliver: delivery(40)]
        []                          | [return: Return.defaultInstance]
        [[deliver: delivery(40)]]   | [return: Return.newBuilder().setAfterDeliver(true).build()]
    }

    def "a payment in two currencies is confirmed: #kind"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(EUR: 0)]
        def asked = request(kind == 'pay' ? [pay: payment(alice, bob, 40, 1, 36, 'EUR')] : [send: money(alice, bob, 40, 1, 'EUR')])

        expect:
        look(asked) == MISSING
        send(asked) == RECORDED
        look(asked) == RECORDED

        where:
        kind << ['pay', 'send']
    }

    def "a refused payment stays refused, with its first reason"() {
        given:
        def request = request(send: money(newAccount(USD: 10), BOB_OUTSIDE, 40))
        send(request)

        expect:
        [look(request), close(request)] == [NO_MONEY, NO_MONEY]
        refusals() == 1
    }

    def "a closed #kind is refused for good, also when it still arrives"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def request = request(kind == 'pay' ? [pay: payment(alice, bob, 40)] : [send: money(alice, BOB_OUTSIDE, 40)])

        expect:
        [close(request), close(request), look(request), send(request)] == [CLOSED] * 4
        balance(alice) == 100
        recorded() == []
        refusals() == 1

        where:
        kind << ['pay', 'send']
    }

    def "the payment of a sender without a balance can be closed"() {
        expect:
        close(request(send: money('acc_unknown', BOB_OUTSIDE, 40))) == CLOSED
    }

    def "a request with #what is an error, and stays as it was recorded"() {
        given:
        def alice = newAccount(USD: 100)
        record(send: money(alice, BOB_OUTSIDE, 40, 1))

        expect:
        [look(request(other(alice))), close(request(other(alice)))] == [DIFFERENT, DIFFERENT]
        refusals() == 0

        where:
        what             | other
        'another amount' | { [send: money(it, BOB_OUTSIDE, 41, 1)] }
        'another fee'    | { [send: money(it, BOB_OUTSIDE, 40, 2)] }
        'another bank'   | { [send: money(it, BOB_OUTSIDE, 40, 1, 'USD', 'NORTH')] }
        'another kind'   | { [pay: payment(it, it, 40, 1, 36, 'EUR')] }
    }

    def "only a first request can be closed, not a #kind"() {
        given:
        record(send: money(newAccount(USD: 100), BOB_OUTSIDE, 40))

        expect:
        close(request(asked)) == INVALID
        refusals() == 0

        where:
        kind      | asked
        'deliver' | [deliver: delivery(40)]
        'return'  | [return: Return.defaultInstance]
    }

    def "a missing payment to someone new opens no account"() {
        given:
        def stranger = OutsideAccount.newBuilder().setName("New $transfer").setBank('Bank').setAccountNumber('99').build()
        def request = request(send: money(newAccount(USD: 100), stranger, 40))

        expect:
        [look(request), close(request)] == [MISSING, CLOSED]
        jdbc.sql('SELECT count(*) FROM accounts WHERE name = ?').param(stranger.name).query(Integer).single() == 0
    }

    def "100 requests in one call each get their own answer, in order"() {
        given:
        def alice = newAccount(USD: 1000)
        def requests = (1..100).collect { named(it, alice) }
        requests.findAll { it.clientId.endsWith('0') }.each { send(it) }
        def wrong = requests[4].toBuilder().setProduct('OTHER').build()
        requests[4] = wrong

        when:
        def answers = confirm(requests.collect { RequestToConfirm.newBuilder().setRequest(it).build() })

        then:
        answers*.clientId == requests*.clientId
        answers[4].product == 'OTHER'
        answers.eachWithIndex { answered, index ->
            assert answered.answer == (index == 4 ? INVALID : requests[index].clientId.endsWith('0') ? RECORDED : MISSING)
        }
    }

    def "101 requests in one call are all an error, and none is closed"() {
        given:
        def alice = newAccount(USD: 1000)
        def log = new LogCapture()

        when:
        def answers = confirm((1..101).collect { RequestToConfirm.newBuilder().setRequest(named(it, alice)).setCloseIfMissing(true).build() })

        then:
        answers.size() == 101
        answers.every { it.answer == INVALID }
        jdbc.sql('SELECT count(*) FROM refused_payments WHERE client_id LIKE ?').param("${transfer}_%".toString()).query(Integer).single() == 0
        new PollingConditions(timeout: 5).eventually { assert log.of(Level.WARN).count { it.formattedMessage.startsWith('Confirm of') } == 1 }

        cleanup:
        log?.close()
    }

    def "a call without a request gets an empty answer, and an empty request is an error"() {
        expect:
        confirm([]) == []
        confirm([RequestToConfirm.defaultInstance])*.answer == [INVALID]
    }

    def "a payment and its close at once, 10 times each: only one of them happens"() {
        given:
        def alice = newAccount(USD: 100)
        def request = request(send: money(alice, BOB_OUTSIDE, 40))

        when:
        def answers = atOnce(20) { index -> index % 2 ? send(request) : close(request) } as Set

        then:
        answers.size() == 1
        answers.first() in [RECORDED, CLOSED]
        balance(alice) == (answers.first() == RECORDED ? 60 : 100)
    }

    def "each answer has a line in the log"() {
        given:
        def log = new LogCapture()
        def soon = new PollingConditions(timeout: 5)
        def alice = newAccount(USD: 100)

        when:
        look(request(send: money(alice, BOB_OUTSIDE, 40)))

        then:
        soon.eventually { assert log.about(transfer)*.formattedMessage == ["The ledger does not have SEND of $transfer".toString()] }

        when:
        record(send: money(alice, BOB_OUTSIDE, 40))
        soon.eventually { assert log.about(transfer).size() == 2 }
        look(request(send: money(alice, BOB_OUTSIDE, 41)))

        then:
        soon.eventually { assert log.about(transfer).size() == 3 }
        with(log.about(transfer).last()) {
            level == Level.WARN
            formattedMessage == "Confirm of SEND of $transfer is an error, and a repeat cannot help"
        }

        cleanup:
        log?.close()
    }

    private Answer look(RecordRequest request) {
        confirm([RequestToConfirm.newBuilder().setRequest(request).build()]).first().answer
    }

    private Answer close(RecordRequest request) {
        confirm([RequestToConfirm.newBuilder().setRequest(request).setCloseIfMissing(true).build()]).first().answer
    }

    private List<ConfirmedRequest> confirm(List<RequestToConfirm> requests) {
        ledger.confirm(ConfirmRequest.newBuilder().addAllRequests(requests).build()).requestsList
    }

    private RecordRequest named(int number, String sender) {
        request(send: money(sender, BOB_OUTSIDE, 1)).toBuilder().setClientId("${transfer}_$number").build()
    }

    private static Answer answer(Outcome outcome, Reason reason = Reason.REASON_UNSPECIFIED) {
        Answer.newBuilder().setOutcome(outcome).setReason(reason).build()
    }
}
