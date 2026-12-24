package com.example.ledger

import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.UnknownAccountException
import com.example.ledger.generated.*
import com.example.transfers.models.accountbalance.AccountBalanceId
import com.example.transfers.models.currency.Currency
import io.grpc.StatusRuntimeException

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

import static com.example.ledger.generated.Outcome.*
import static com.example.ledger.generated.Reason.*

class RecordSpec extends LedgerSpecification {

    def cleanup() {
        booksAreRight()
    }

    def "a hold sets the money and the fee aside, and #steps leaves #balance"() {
        given:
        def alice = newAccount(USD: 100)

        expect:
        record(hold: payment(alice, BANK, 40, 1)).outcome == OUTCOME_RECORDED
        this.balance(alice) == [100, 41]

        when:
        def answers = steps.collect { "$it"().outcome }

        then:
        answers.every { it == OUTCOME_RECORDED }
        this.balance(alice) == balance

        where:
        steps               || balance
        ['post']            || [59, 0]
        ['cancel']          || [100, 0]
        ['post', 'reverse'] || [99, 0]
    }

    def "through a bank, the money waits on the clearing account of that bank"() {
        given:
        def alice = newAccount(USD: 100)
        def held = [(alice): -41, bank_clearing_PARTNER_USD: 40, fee_income_USD: 1]

        when:
        record(hold: payment(alice, BANK, 40, 1))
        post()
        reverse()

        then:
        recorded() == ['HOLD', 'POST', 'REVERSE']
        entries('HOLD') == held
        entries('POST') == held
        entries('REVERSE') == [(alice): 40, bank_clearing_PARTNER_USD: -40]
    }

    def "between two currencies, our exchange accounts stand between the sender and the bank"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        record(hold: payment(alice, BANK, 40, 1, 36.8, 'EUR'))
        post()
        reverse()

        then:
        recorded() == ['HOLD', 'HOLD:PAYOUT', 'POST', 'POST:PAYOUT', 'REVERSE', 'REVERSE:PAYOUT']
        entries('POST') == [(alice): -41, exchange_USD: 40, fee_income_USD: 1]
        entries('POST:PAYOUT') == [exchange_EUR: -36.8, bank_clearing_PARTNER_EUR: 36.8]
        entries('REVERSE') == [(alice): 40, exchange_USD: -40]
        entries('REVERSE:PAYOUT') == [exchange_EUR: 36.8, bank_clearing_PARTNER_EUR: -36.8]
        balance(alice) == [99, 0]
    }

    def "money moves between two customers at once"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        expect:
        record(pay: payment(alice, bob, 40, 1)).outcome == OUTCOME_RECORDED
        entries('MOVE') == [(alice): -41, (bob): 40, fee_income_USD: 1]
        balance(alice) == [59, 0]
        balance(bob) == [40, 0]
    }

    def "a customer can pay another one, or themselves, in another currency"() {
        given:
        def alice = newAccount(USD: 100, EUR: 0)
        def receiver = toHerself ? alice : newAccount(EUR: 0)

        expect:
        record(pay: payment(alice, receiver, 40, 1, 36.8, 'EUR')).outcome == OUTCOME_RECORDED
        entries('MOVE:PAYOUT') == [exchange_EUR: -36.8, (receiver): 36.8]
        balance(alice) == [59, 0]
        balance(receiver, 'EUR') == [36.8, 0]

        where:
        toHerself << [false, true]
    }

    def "a scheduled payment to a customer is held in transit, and paid with exactly that money"() {
        given:
        def (alice, bob) = [newAccount(USD: 41), newAccount(USD: 0)]

        when:
        record(hold: payment(alice, bob, 40, 1))

        then: 'nothing of the receiver is touched yet'
        entries('HOLD') == [(alice): -41, in_transit_USD: 40, fee_income_USD: 1]
        balance(alice) == [41, 41]
        balance(bob) == [0, 0]

        expect: 'the held money is enough, although nothing else is left'
        record(payHeld: payment(alice, bob, 40, 1)).outcome == OUTCOME_RECORDED
        recorded() == ['CANCEL', 'HOLD', 'MOVE']
        balance(alice) == [0, 0]
        balance(bob) == [40, 0]

        and: 'a repeat changes nothing'
        record(payHeld: payment(alice, bob, 40, 1)).outcome == OUTCOME_RECORDED
        record(hold: payment(alice, bob, 40, 1)).outcome == OUTCOME_RECORDED
        balance(alice) == [0, 0]
        balance(bob) == [40, 0]
    }

    def "a scheduled payment with a fixed price holds both currencies from the start"() {
        given:
        def (alice, bob) = [newAccount(USD: 41), newAccount(EUR: 0)]
        def fixed = payment(alice, bob, 40, 1, 36.8, 'EUR')

        expect:
        record(hold: fixed).outcome == OUTCOME_RECORDED
        entries('HOLD:PAYOUT') == [exchange_EUR: -36.8, in_transit_EUR: 36.8]
        record(payHeld: fixed).outcome == OUTCOME_RECORDED
        balance(alice) == [0, 0]
        balance(bob, 'EUR') == [36.8, 0]
    }

    def "at the rate of the payment date, only the sender's money is held at first: #receiver"() {
        given:
        def (alice, bob) = [newAccount(USD: 41), newAccount(EUR: 0)]

        expect:
        record(holdSent: sent(alice, 40, 1)).outcome == OUTCOME_RECORDED
        recorded() == ['HOLD']
        balance(alice) == [41, 41]

        when:
        def answers = receiver == 'a bank'
                ? [record(holdPayout: payout(36.8)), post()]
                : [record(payHeld: payment(alice, bob, 40, 1, 36.8, 'EUR'))]

        then:
        answers.every { it.outcome == OUTCOME_RECORDED }
        balance(alice) == [0, 0]
        entries("$last:PAYOUT") == [exchange_EUR: -36.8, (receiver == 'a bank' ? 'bank_clearing_PARTNER_EUR' : bob): 36.8]

        where:
        receiver     | last
        'a bank'     | 'POST'
        'a customer' | 'MOVE'
    }

    def "the held money can be released again when the rate fell too far"() {
        given:
        def alice = newAccount(USD: 41)
        record(holdSent: sent(alice, 40, 1))

        expect:
        cancel().outcome == OUTCOME_RECORDED
        balance(alice) == [41, 0]
    }

    def "a repeat gets the first answer and changes nothing, however the amount is written"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold: payment(alice, BANK, 40, 1))

        expect:
        record(hold: payment(alice, BANK, 40, 1)).outcome == OUTCOME_RECORDED
        record(hold: payment(alice, BANK, '40.00', '1.0')).outcome == OUTCOME_RECORDED
        balance(alice) == [100, 41]
    }

    def "each request can be repeated after the later ones, and changes nothing"() {
        given:
        def alice = newAccount(USD: 40)
        def requests = [{ record(hold: payment(alice, BANK, 40)) }, { post() }, { reverse() }]
        requests*.call()

        expect:
        requests*.call()*.outcome.every { it == OUTCOME_RECORDED }
        balance(alice) == [40, 0]
        recorded() == ['HOLD', 'POST', 'REVERSE']
    }

    def "a refusal stays, also when the money arrives later or the amounts are others"() {
        given: 'enough for the amount, but not for the fee'
        def alice = newAccount(USD: 40.99)

        when:
        def first = record(hold: payment(alice, BANK, 40, 1))
        jdbc.sql('UPDATE balances SET starting_balance = 500, posted_balance = 500 WHERE account_id = ?').param(alice).update()

        then:
        [first, record(hold: payment(alice, BANK, 40, 1)), record(hold: payment(alice, BANK, 30))]
                .every { it.outcome == OUTCOME_REFUSED && it.reason == REASON_INSUFFICIENT_FUNDS }
        recorded() == []
        balance(alice) == [500, 0]
    }

    def "a payout that is held cannot be held again in another currency"() {
        given:
        record(holdSent: sent(newAccount(USD: 100), 40, 1))
        record(holdPayout: payout(36.8))

        expect:
        record(holdPayout: payout(54, 'CAD')).reason == REASON_DIFFERENT_AMOUNTS
        recorded() == ['HOLD', 'HOLD:PAYOUT']
    }

    def "a refused payment stays refused in another currency"() {
        given:
        def alice = newAccount(USD: 10, EUR: 100)
        def first = payment(alice, BANK, 40)
        record(hold: first)

        expect:
        record(hold: first.toBuilder().setSenderCurrency('EUR').setReceiverCurrency('EUR').build()).outcome == OUTCOME_REFUSED
        balance(alice, 'EUR') == [100, 0]
    }

    def "held money cannot be spent"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold: payment(alice, BANK, 60))
        transfer = "${transfer}b"

        expect:
        record(hold: payment(alice, BANK, 41)).reason == REASON_INSUFFICIENT_FUNDS
        balance(alice) == [100, 60]
    }

    def "the same hold with another #what is an error"() {
        given:
        def (alice, bob) = [newAccount(USD: 100, EUR: 100), newAccount(USD: 100)]
        def first = payment(alice, BANK, 40, 1)
        record(hold: first)

        when:
        def answer = record(hold: first.toBuilder().tap(change.curry(bob)).build())

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_DIFFERENT_AMOUNTS
        balance(alice) == [100, 41]
        balance(alice, 'EUR') == [100, 0]
        balance(bob) == [100, 0]

        where:
        what                | change
        'amount'            | { other, it -> it.setSentAmount('41').setReceivedAmount('41') }
        'fee'               | { other, it -> it.setFee('2') }
        'sender'            | { other, it -> it.setSenderAccountId(other) }
        'bank'              | { other, it -> it.setReceiverBank('NORTH') }
        'receiver currency' | { other, it -> it.setReceiverCurrency('EUR').setReceivedAmount('36.8') }
        'currency'          | { other, it -> it.setSenderCurrency('EUR').setReceiverCurrency('EUR') }
    }

    def "#who is an unknown account"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(EUR: 5)]
        def (sender, receiver) = accounts.call(alice, bob)

        when:
        def answer = record(pay: payment(sender, receiver, 40))

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_UNKNOWN_ACCOUNT
        balance(alice) == [100, 0]
        recorded() == []

        where:
        who                                       | accounts
        'a receiver that nobody has'              | { a, b -> [a, 'nobody'] }
        'a sender that nobody has'                | { a, b -> ['nobody', a] }
        'a receiver without a balance in dollars' | { a, b -> [a, b] }
        'our own account as the sender'           | { a, b -> ['exchange_USD', a] }
        'our own account as the receiver'         | { a, b -> [a, 'fee_income_USD'] }
    }

    def "a hold cannot be #second after #first, and nothing of the second is left behind"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold: payment(alice, BANK, 40))
        "$first"()
        def before = balance(alice)

        expect:
        "$second"().reason == REASON_INVALID_REQUEST
        balance(alice) == before

        where:
        first    | second
        'post'   | 'cancel'
        'cancel' | 'post'
    }

    def "#what is an error, and it is not remembered as a refusal"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        record(earlier.call(alice, bob))
        def before = balance(alice)

        when:
        def answer = record(request.call(alice, bob))

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_INVALID_REQUEST
        balance(alice) == before
        jdbc.sql('SELECT COUNT(*) FROM refused_transactions WHERE transfer_id = ?').param(transfer).query(Integer).single() == 0

        where:
        what                                        | earlier                                  | request
        'a post without a hold'                     | { a, b -> [:] }                          | { a, b -> [post: Post.defaultInstance] }
        'a cancel without a hold'                   | { a, b -> [:] }                          | { a, b -> [cancel: Cancel.defaultInstance] }
        'a reversal before the post'                | { a, b -> [hold: payment(a, BANK, 40)] } | { a, b -> [reverse: Reverse.defaultInstance] }
        'a payout without a hold of the sender'     | { a, b -> [:] }                          | { a, b -> [holdPayout: payout(36.8)] }
        'a post of a hold for a customer'           | { a, b -> [hold: payment(a, b, 40)] }    | { a, b -> [post: Post.defaultInstance] }
        'a post before the payout is held'          | { a, b -> [holdSent: sent(a, 40, 1)] }   | { a, b -> [post: Post.defaultInstance] }
        'held money that was never held'            | { a, b -> [:] }                          | { a, b -> [payHeld: payment(a, b, 40)] }
        'more than was held'                        | { a, b -> [hold: payment(a, b, 40)] }    | { a, b -> [payHeld: payment(a, b, 41)] }
        'another fee than was held'                 | { a, b -> [hold: payment(a, b, 40)] }    | { a, b -> [payHeld: payment(a, b, 40, 1)] }
        'money held for a bank, paid to a customer' | { a, b -> [hold: payment(a, BANK, 40)] } | { a, b -> [payHeld: payment(a, b, 40)] }
        'a payment at once to a bank'               | { a, b -> [:] }                          | { a, b -> [pay: payment(a, BANK, 40)] }
    }

    def "after #earlier, a #request cannot follow, and nothing changes"() {
        given:
        def (alice, bob) = [newAccount(USD: 100, EUR: 0), newAccount(USD: 100, EUR: 0)]
        def requests = [
                'hold for a bank'    : [hold: payment(alice, BANK, 40, 1)],
                'hold for a customer': [hold: payment(alice, bob, 40, 1)],
                'sent hold'          : [holdSent: sent(alice, 40, 1)],
                'payout'             : [holdPayout: payout(36.8)],
                'payout in dollars'  : [holdPayout: payout(500, 'USD')],
                'payment'            : [pay: payment(alice, bob, 40, 1)],
                'payment by another' : [pay: payment(bob, alice, 40, 1)],
                'held payment'       : [payHeld: payment(alice, bob, 40, 1)],
                'paid at the new rate': [payHeld: payment(alice, bob, 40, 1, 36.8, 'EUR')],
                'held euro payment'  : [payHeld: payment(alice, bob, 40, 1, 1000, 'EUR')],
                'post'               : [post: Post.defaultInstance],
                'cancel'             : [cancel: Cancel.defaultInstance],
                'reversal'           : [reverse: Reverse.defaultInstance]]
        assert earlier.every { record(requests[it]).outcome == OUTCOME_RECORDED }
        def before = [balance(alice), balance(bob), balance(bob, 'EUR'), recorded()]

        when:
        def answer = record(requests[request])

        then:
        answer.outcome == OUTCOME_ERROR
        [balance(alice), balance(bob), balance(bob, 'EUR'), recorded()] == before

        and: 'each earlier one still gets its first answer'
        earlier.every { record(requests[it]).outcome == OUTCOME_RECORDED }

        where:
        earlier                                  | request
        ['sent hold', 'cancel']                  | 'payout'
        ['sent hold', 'paid at the new rate']     | 'payout'
        ['sent hold', 'paid at the new rate']     | 'cancel'
        ['sent hold']                            | 'payout in dollars'
        ['sent hold', 'payout']                  | 'held payment'
        ['hold for a bank']                      | 'payment'
        ['hold for a bank']                      | 'payment by another'
        ['hold for a bank', 'post']              | 'payment'
        ['hold for a bank', 'cancel']            | 'payment'
        ['hold for a bank']                      | 'payout'
        ['hold for a bank', 'cancel']            | 'reversal'
        ['hold for a bank', 'post', 'reversal']  | 'cancel'
        ['payment']                              | 'hold for a bank'
        ['payment']                              | 'sent hold'
        ['payment']                              | 'cancel'
        ['hold for a customer', 'held payment']  | 'cancel'
        ['hold for a customer', 'cancel']        | 'held payment'
        ['hold for a customer']                  | 'held euro payment'
    }

    def "a refused transfer stays refused for every way to pay, and has nothing to post"() {
        given:
        def (alice, bob) = [newAccount(USD: 40), newAccount(USD: 0)]
        record(pay: payment(alice, bob, 40, 1))

        expect:
        [[hold: payment(alice, BANK, 10)], [holdSent: sent(alice, 10, 0)], [pay: payment(alice, bob, 10)]]
                .every { record(it).reason == REASON_INSUFFICIENT_FUNDS }
        post().outcome == OUTCOME_ERROR
        recorded() == []
    }

    def "a hold for a customer that nobody knows is found at once"() {
        given:
        def alice = newAccount(USD: 100)

        expect:
        record(hold: payment(alice, 'nobody', 40)).reason == REASON_UNKNOWN_ACCOUNT
        balance(alice) == [100, 0]
    }

    def "a #what and a cancel at once, 10 times each: only one of the two is recorded"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(EUR: 0)]
        record(holdSent: sent(alice, 40, 1))
        def other = what == 'payout' ? [holdPayout: payout(36.8)] : [payHeld: payment(alice, bob, 40, 1, 36.8, 'EUR')]

        when:
        atOnce(20) { index -> index % 2 ? record(other) : cancel() }

        then:
        recorded() in results
        balance(alice)[1] == 0 as BigDecimal

        where:
        what           || results
        'held payment' || [['CANCEL', 'HOLD'], ['CANCEL', 'HOLD', 'MOVE', 'MOVE:PAYOUT']]
        'payout'       || [['CANCEL', 'HOLD'], ['CANCEL', 'CANCEL:PAYOUT', 'HOLD', 'HOLD:PAYOUT']]
    }

    def "a held payment that was made is an error when it is repeated with other amounts"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        record(hold: payment(alice, bob, 40, 1))
        record(payHeld: payment(alice, bob, 40, 1))

        expect:
        record(payHeld: payment(alice, bob, 41, 1)).reason == REASON_DIFFERENT_AMOUNTS
        record(payHeld: payment(alice, bob, 40, 1)).outcome == OUTCOME_RECORDED
        balance(alice) == [59, 0]
    }

    def "a cancel that comes together with its hold never says that the account is unknown"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        def reasons = atOnce(20) { index -> (index % 2 ? record(hold: payment(alice, BANK, 40)) : cancel()).reason }

        then:
        !(REASON_UNKNOWN_ACCOUNT in reasons)
        cancel().outcome == OUTCOME_RECORDED
        balance(alice) == [100, 0]
    }

    def "a hold and a payment at once, 10 times each: the money is taken once"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        when:
        atOnce(20) { index -> index % 2 ? record(hold: payment(alice, BANK, 40)) : record(pay: payment(alice, bob, 40)) }

        then:
        recorded() in [['HOLD'], ['MOVE']]
        balance(alice)[0] - balance(alice)[1] == 60
    }

    def "a hold and a payment of one transfer at once, in two currencies: only one of them takes money"() {
        given:
        def (alice, bob) = [newAccount(USD: 1000, EUR: 1000), newAccount(EUR: 0)]

        expect:
        (1..20).every { number ->
            transfer = "currencies_${alice}_$number"
            def requests = [
                    request(hold: payment(alice, BANK, 10)),
                    request(pay: payment(alice, bob, 10, 0, 10, 'EUR').toBuilder().setSenderCurrency('EUR').build())]
            def answers = atOnce(2) { index -> ledger.record(requests[index]).answer }
            answers*.outcome.toSet() == [OUTCOME_RECORDED, OUTCOME_ERROR].toSet() && recorded().size() == 1
        }
    }

    def "two senders for one transfer at once, one without money: it is recorded or refused, and never both"() {
        given:
        def (rich, poor) = [newAccount(USD: 1000), newAccount(USD: 0)]

        expect:
        (1..20).every { number ->
            transfer = "senders_${rich}_$number"
            def requests = [request(hold: payment(rich, BANK, 10)), request(hold: payment(poor, BANK, 10))]
            atOnce(2) { index -> ledger.record(requests[index]).answer }
            def refused = jdbc.sql('SELECT id FROM refused_transactions WHERE transfer_id = ?').param(transfer).query(String).list()
            recorded().size() + refused.size() == 1
        }
    }

    def "one transfer cannot use what another one holds"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        record(hold: payment(alice, bob, 40))
        def first = transfer
        transfer = "${first}b"

        expect:
        cancel().reason == REASON_INVALID_REQUEST
        record(payHeld: payment(alice, bob, 40)).reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 40]
    }

    def "many unknown accounts do not fill the log"() {
        when:
        def ids = (1..1000).collect { new AccountBalanceId("account_$it", Currency.USD) } as Set

        then:
        new UnknownAccountException(ids).message.size() < 400
    }

    def "a wrong value cannot start a new log line or fill the log"() {
        when:
        def message = new InvalidLedgerRequestException(InvalidLedgerRequestException.Field.TRANSFER_ID, 'a\nb' + 'x' * 5000).message

        then:
        message.contains('a?bx')
        message.size() < 200
    }

    def "a payment with #problem gets an answer, and nothing changes"() {
        given:
        def alice = newAccount(USD: 100, JPY: 100)

        when:
        def answer = record(hold: payment(alice, BANK, 40, 1).toBuilder().tap(change).build())

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 0]
        recorded() == []

        where:
        problem                               | change
        'no sender'                           | { it.clearSenderAccountId() }
        'no receiver'                         | { it.clearReceiver() }
        'a receiver without an id'            | { it.setReceiverAccountId('') }
        'the sender as the receiver'          | { it.setReceiverAccountId(it.senderAccountId) }
        'a bank that we do not have'          | { it.setReceiverBank('OTHER') }
        'an unknown currency'                 | { it.setSenderCurrency('XXX') }
        'no currency for the receiver'        | { it.clearReceiverCurrency() }
        'no amount'                           | { it.clearSentAmount() }
        'no fee, not even zero'               | { it.clearFee() }
        'an amount of zero'                   | { it.setSentAmount('0').setReceivedAmount('0') }
        'a negative amount'                   | { it.setSentAmount('-40').setReceivedAmount('-40') }
        'a negative fee'                      | { it.setFee('-1') }
        'an amount that is not a number'      | { it.setSentAmount('forty') }
        'an amount with a huge exponent'      | { it.setSentAmount('1E+999999999') }
        'more digits than the tables hold'    | { it.setSentAmount('1' * 17).setReceivedAmount('1' * 17) }
        'half a cent'                         | { it.setSentAmount('40.005').setReceivedAmount('40.005') }
        'half a yen'                          | { it.setReceiverCurrency('JPY').setReceivedAmount('0.5') }
        'another amount in the same currency' | { it.setReceivedAmount('39') }
    }

    def "a request with #problem is an invalid request"() {
        given:
        transfer = id

        expect:
        record(request).reason == REASON_INVALID_REQUEST

        where:
        problem               | id         | request
        'no transfer id'      | ''         | [post: Post.defaultInstance]
        'a transfer id of 65' | 'x' * 65   | [post: Post.defaultInstance]
        'a zero byte'         | 'a\u0000b' | [post: Post.defaultInstance]
        'nothing to do'       | 'none'     | [:]
    }

    def "20 of the same hold at once are recorded once"() {
        given:
        def alice = newAccount(USD: 1000)

        when:
        def answers = atOnce(20) { record(hold: payment(alice, BANK, 40)) }

        then:
        answers.every { it.outcome == OUTCOME_RECORDED }
        balance(alice) == [1000, 40]
        recorded() == ['HOLD']
    }

    def "20 of the same payout at once, which locks no balance, are recorded once"() {
        given:
        record(holdSent: sent(newAccount(USD: 100), 40, 1))

        when:
        def answers = atOnce(20) { record(holdPayout: payout(36.8)) }

        then:
        answers.every { it.outcome == OUTCOME_RECORDED }
        recorded() == ['HOLD', 'HOLD:PAYOUT']
        entries('HOLD:PAYOUT') == [exchange_EUR: -36.8, bank_clearing_PARTNER_EUR: 36.8]
    }

    def "a post and a cancel at once, 10 times each: only one of the two is recorded"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold: payment(alice, BANK, 40))

        when:
        def answers = atOnce(20) { index -> index % 2 ? post() : cancel() }

        then:
        answers.count { it.outcome == OUTCOME_RECORDED } == 10
        answers.count { it.reason == REASON_INVALID_REQUEST } == 10
        balance(alice) == [60, 0] || balance(alice) == [100, 0]
    }

    def "of 20 different holds at once, only those that the money covers are recorded"() {
        given:
        def alice = newAccount(USD: 100)
        def requests = (1..20).collect { number ->
            transfer = "many_${number}"
            request(hold: payment(alice, BANK, 30))
        }

        when:
        def answers = atOnce(20) { index -> ledger.record(requests[index]).answer.outcome }

        then:
        answers.count(OUTCOME_RECORDED) == 3
        answers.count(OUTCOME_REFUSED) == 17
        balance(alice) == [100, 90]
    }

    def "transfers in opposite directions at once do not block each other"() {
        given:
        def (alice, bob) = [newAccount(USD: 1000), newAccount(USD: 1000)]
        def requests = (0..19).collect { number ->
            transfer = "cross_${number}"
            request(pay: number % 2 ? payment(alice, bob, 10) : payment(bob, alice, 10))
        }

        when:
        def answers = atOnce(20) { index -> ledger.record(requests[index]).answer.outcome }

        then:
        answers.every { it == OUTCOME_RECORDED }
        balance(alice) == [1000, 0]
        balance(bob) == [1000, 0]
    }

    def "a call that the ledger cannot carry out fails, so the caller asks again"() {
        given: 'a balance row that another transaction has locked for longer than a request waits'
        def alice = newAccount(USD: 100)
        def lock = dataSource.connection
        lock.autoCommit = false
        lock.createStatement().execute("SELECT * FROM balances WHERE account_id = '$alice' FOR UPDATE")

        when:
        record(hold: payment(alice, BANK, 40))

        then:
        thrown(StatusRuntimeException)

        when:
        lock.rollback()

        then:
        record(hold: payment(alice, BANK, 40)).outcome == OUTCOME_RECORDED

        cleanup:
        lock.close()
    }

    private static <T> List<T> atOnce(int copies, Closure<T> call) {
        def ready = new CountDownLatch(copies)
        def pool = Executors.newFixedThreadPool(copies)
        try {
            def work = (0..<copies).collect { index ->
                { ->
                    ready.countDown()
                    ready.await()
                    call.maximumNumberOfParameters ? call(index) : call()
                } as Callable<T>
            }
            return pool.invokeAll(work)*.get()
        } finally {
            pool.shutdownNow()
        }
    }
}
