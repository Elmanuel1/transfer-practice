package com.example.ledger

import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.UnknownAccountException
import com.example.ledger.generated.*
import com.example.transfers.models.accountbalance.AccountBalanceId
import com.example.transfers.models.currency.Currency
import io.grpc.StatusRuntimeException

import static com.example.ledger.generated.Outcome.*
import static com.example.ledger.generated.Reason.*

class RecordSpec extends LedgerSpecification {

    def cleanup() {
        booksAreRight()
    }

    def "a payment of 40 dollars with a fee of 1 is two transactions, and each has a debit and a credit"() {
        given:
        def alice = newAccount(USD: 100)

        expect:
        record(send: money(alice, BOB_OUTSIDE, 40, 1)).outcome == OUTCOME_RECORDED
        recorded() == [[alice, 'in_transit', 40, 'USD'], [alice, 'fee_income', 1, 'USD']]
        entries() == [
                [alice, -40, 'USD', 'Bob', 'Sent'],
                ['in_transit', 40, 'USD', alice, 'Received'],
                [alice, -1, 'USD', 'fee_income', 'Fee'],
                ['fee_income', 1, 'USD', alice, 'Fee']]
        balance(alice) == 59
    }

    def "after #steps, the sender has #left"() {
        given:
        def alice = newAccount(USD: 100)
        record(send: money(alice, BOB_OUTSIDE, 40, 1))

        expect:
        steps.every { "$it"().outcome == OUTCOME_RECORDED }
        balance(alice) == left

        where:
        steps                                || left
        ['deliver']                          || 59
        ['giveBack']                         || 100
        ['deliver', 'giveBackAfterDeliver']  || 99
    }

    def "a delivered payment waits on the clearing account of the bank that paid it, and the statement names only people"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        record(send: money(alice, BOB_OUTSIDE, 40, 1, 'USD', 'NORTH'))
        deliver(40, 'USD', 'NORTH')
        giveBackAfterDeliver()

        then:
        recorded().drop(2) == [['in_transit', 'bank_clearing_NORTH', 40, 'USD'], ['bank_clearing_NORTH', alice, 40, 'USD']]
        statement(alice) == [['Sent', 'Bob', -40, 'USD'], ['Fee', null, -1, 'USD'], ['Returned', 'Bob', 40, 'USD']]
    }

    def "a payment that did not happen gives back the fee too, as a line of its own"() {
        given:
        def alice = newAccount(USD: 100)
        record(send: money(alice, BOB_OUTSIDE, 40, 1))

        when:
        giveBack()

        then:
        statement(alice).drop(2).toSet() == [['Returned', 'Bob', 40, 'USD'], ['Fee returned', null, 1, 'USD']] as Set
    }

    def "between two currencies, our exchange account stands between the transactions"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        record(send: money(alice, BOB_OUTSIDE, 40, 1, 'EUR'))
        deliver(36.8, 'EUR')
        giveBackAfterDeliver()

        then:
        recorded().drop(2) == [
                ['in_transit', 'exchange', 40, 'USD'], ['exchange', 'bank_clearing_PARTNER', 36.8, 'EUR'],
                ['bank_clearing_PARTNER', 'exchange', 36.8, 'EUR'], ['exchange', alice, 40, 'USD']]
        balance(alice) == 99
    }

    def "money moves between two customers at once"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        expect:
        record(pay: payment(alice, bob, 40, 1)).outcome == OUTCOME_RECORDED
        recorded() == [[alice, bob, 40, 'USD'], [alice, 'fee_income', 1, 'USD']]
        balance(alice) == 59
        balance(bob) == 40
    }

    def "a customer can pay another one, or themselves, in another currency"() {
        given:
        def alice = newAccount(USD: 100, EUR: 0)
        def receiver = toHerself ? alice : newAccount(EUR: 0)

        expect:
        record(pay: payment(alice, receiver, 40, 1, 36.8, 'EUR')).outcome == OUTCOME_RECORDED
        recorded().take(2) == [[alice, 'exchange', 40, 'USD'], ['exchange', receiver, 36.8, 'EUR']]
        balance(alice) == 59
        balance(receiver, 'EUR') == 36.8

        where:
        toHerself << [false, true]
    }

    def "a payment to a customer can wait, and the receiver has nothing until it is delivered"() {
        given:
        def (alice, bob) = [newAccount(USD: 41), newAccount((currency): 0)]

        when:
        record(send: money(alice, bob, 40, 1, currency))

        then:
        balance(alice) == 0
        balance(bob, currency) == 0

        expect: 'a repeat changes nothing'
        (1..2).every { deliver(received, currency, '').outcome == OUTCOME_RECORDED }
        record(send: money(alice, bob, 40, 1, currency)).outcome == OUTCOME_RECORDED
        balance(alice) == 0
        balance(bob, currency) == received

        where:
        currency | received
        'USD'    | 40
        'EUR'    | 36.8
    }

    def "someone outside has one account, whoever pays them, and another name has its own"() {
        given:
        def (alice, carol) = [newAccount(USD: 100), newAccount(USD: 100)]
        def receiver = BOB_OUTSIDE.toBuilder().setAccountNumber("${NEXT.incrementAndGet()}").build()
        def pays = { String who, OutsideAccount to ->
            transfer = "${transfer}x"
            assert record(send: money(who, to, 10)).outcome == OUTCOME_RECORDED
        }

        when:
        pays(alice, receiver)
        pays(alice, receiver)
        pays(carol, receiver)
        pays(carol, receiver.toBuilder().setName('Robert').build())

        then:
        statement(carol)*.get(1) == ['Bob', 'Robert']
        jdbc.sql("SELECT name FROM accounts WHERE account_number = ? ORDER BY name").param(receiver.accountNumber).query(String).list() == ['Bob', 'Robert']

        and: 'all that was paid to that bank and account'
        jdbc.sql("""SELECT -sum(e.amount) FROM ledger_entries e JOIN accounts a ON a.id = e.other_account_id
                WHERE a.bank = 'Bobs bank' AND a.account_number = ?""").param(receiver.accountNumber).query(BigDecimal).single() == 40
    }

    def "clearing the details of someone outside keeps what was recorded, and the payment can still go on"() {
        given:
        def alice = newAccount(USD: 100)
        def receiver = BOB_OUTSIDE.toBuilder().setAccountNumber("${NEXT.incrementAndGet()}").build()
        record(send: money(alice, receiver, 40))

        when:
        jdbc.sql('UPDATE accounts SET name = NULL, bank = NULL, account_number = NULL WHERE account_number = ?').param(receiver.accountNumber).update()

        then:
        deliver().outcome == OUTCOME_RECORDED
        statement(alice) == [['Sent', null, -40, 'USD']]
    }

    def "a late repeat of a #first payment does not bring back details that were cleared"() {
        given:
        def alice = newAccount(USD: 100)
        def receiver = BOB_OUTSIDE.toBuilder().setAccountNumber("${NEXT.incrementAndGet()}").build()
        record(send: money(alice, receiver, amount))
        jdbc.sql('UPDATE accounts SET name = NULL, bank = NULL, account_number = NULL WHERE account_number = ?').param(receiver.accountNumber).update()

        when:
        def repeat = record(send: money(alice, receiver, amount))

        then:
        repeat.outcome == outcome
        repeat.reason == reason
        jdbc.sql('SELECT count(*) FROM accounts WHERE account_number = ?').param(receiver.accountNumber).query(Integer).single() == 0
        balance(alice) == left

        where:
        first      | amount | outcome         | reason                    | left
        'recorded' | 40     | OUTCOME_ERROR   | REASON_DIFFERENT_AMOUNTS  | 60
        'refused'  | 400    | OUTCOME_REFUSED | REASON_INSUFFICIENT_FUNDS | 100
    }

    def "a repeat gets the first answer and changes nothing, however the amount is written"() {
        given:
        def alice = newAccount(USD: 100)
        record(send: money(alice, BOB_OUTSIDE, 40, 1))

        expect:
        record(send: money(alice, BOB_OUTSIDE, 40, 1)).outcome == OUTCOME_RECORDED
        record(send: money(alice, BOB_OUTSIDE, '40.00', '1.0')).outcome == OUTCOME_RECORDED
        balance(alice) == 59
    }

    def "each request can be repeated after the later ones, and changes nothing"() {
        given:
        def alice = newAccount(USD: 40)
        def requests = [{ record(send: money(alice, BOB_OUTSIDE, 40)) }, { deliver() }, { giveBackAfterDeliver() }]
        requests*.call()

        expect:
        requests*.call()*.outcome.every { it == OUTCOME_RECORDED }
        balance(alice) == 40
        recorded().size() == 3
    }

    def "a refusal stays, also when the money arrives later or the amounts are others"() {
        given: 'enough for the amount, but not for the fee'
        def alice = newAccount(USD: 40.99)

        when:
        def first = record(send: money(alice, BOB_OUTSIDE, 40, 1))
        jdbc.sql('UPDATE balances SET starting_balance = 500, balance = 500 WHERE account_id = ?').param(alice).update()

        then:
        [first, record(send: money(alice, BOB_OUTSIDE, 40, 1)), record(send: money(alice, BOB_OUTSIDE, 30))]
                .every { it.outcome == OUTCOME_REFUSED && it.reason == REASON_INSUFFICIENT_FUNDS }
        recorded() == []
        refusals() == 1
        balance(alice) == 500
    }

    def "money that was delivered cannot be delivered again with another #what"() {
        given:
        record(send: money(newAccount(USD: 100), BOB_OUTSIDE, 40, 1, 'EUR'))
        deliver(36.8, 'EUR')

        expect:
        deliver(received, 'EUR', bank).reason == reason
        recorded().size() == 4

        where:
        what     | received | bank      | reason
        'amount' | 37       | 'PARTNER' | REASON_DIFFERENT_AMOUNTS
        'bank'   | 36.8     | 'NORTH'   | REASON_INVALID_REQUEST
    }

    def "a refused payment stays refused in another currency, and for every way to pay"() {
        given:
        def (alice, bob) = [newAccount(USD: 10, EUR: 100), newAccount(USD: 0, EUR: 0)]
        record(send: money(alice, BOB_OUTSIDE, 40))

        expect:
        [[send: money(alice, BOB_OUTSIDE, 40).toBuilder().setSenderCurrency('EUR').setReceiverCurrency('EUR').build()],
         [send: money(alice, bob, 5)], [pay: payment(alice, bob, 5)]]
                .every { record(it).reason == REASON_INSUFFICIENT_FUNDS }
        deliver().outcome == OUTCOME_ERROR
        balance(alice) == 10
        balance(alice, 'EUR') == 100
    }

    def "money in transit cannot be spent"() {
        given:
        def alice = newAccount(USD: 100)
        record(send: money(alice, BOB_OUTSIDE, 60))
        transfer = "${transfer}b"

        expect:
        record(send: money(alice, BOB_OUTSIDE, 41)).reason == REASON_INSUFFICIENT_FUNDS
        balance(alice) == 40
    }

    def "the same send with another #what is an error"() {
        given:
        def (alice, bob) = [newAccount(USD: 100, EUR: 100), newAccount(USD: 100)]
        def first = money(alice, BOB_OUTSIDE, 40, 1)
        record(send: first)

        when:
        def answer = record(send: first.toBuilder().tap(change.curry(bob)).build())

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_DIFFERENT_AMOUNTS
        balance(alice) == 59
        balance(alice, 'EUR') == 100
        balance(bob) == 100

        where:
        what              | change
        'amount'          | { other, it -> it.setSentAmount('41') }
        'fee'             | { other, it -> it.setFee('2') }
        'missing fee'     | { other, it -> it.setFee('0') }
        'sender'          | { other, it -> it.setSenderAccountId(other) }
        'receiver'        | { other, it -> it.setReceiverAccountId(other).clearPayingBank() }
        'paying bank'     | { other, it -> it.setPayingBank('NORTH') }
        'person outside'  | { other, it -> it.receiverOutsideBuilder.setName('Mallory') }
        'currency'        | { other, it -> it.setSenderCurrency('EUR').setReceiverCurrency('EUR') }
        'currency for the receiver' | { other, it -> it.setReceiverCurrency('EUR') }
    }

    def "#who is an unknown account"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(EUR: 5)]
        def (sender, receiver) = accounts.call(alice, bob)

        when:
        def answers = [record(pay: payment(sender, receiver, 40)), record(send: money(sender, receiver, 40))]

        then:
        answers.every { it.outcome == OUTCOME_ERROR && it.reason == REASON_UNKNOWN_ACCOUNT }
        balance(alice) == 100
        recorded() == []
        refusals() == 0

        where:
        who                                       | accounts
        'a receiver that nobody has'              | { a, b -> [a, 'nobody'] }
        'a sender that nobody has'                | { a, b -> ['nobody', a] }
        'a receiver without a balance in dollars' | { a, b -> [a, b] }
        'our own account as the sender'           | { a, b -> ['exchange', a] }
        'our own account as the receiver'         | { a, b -> [a, 'fee_income'] }
    }

    def "after #earlier, a #request cannot follow, and nothing changes"() {
        given:
        def (alice, bob) = [newAccount(USD: 100, EUR: 0), newAccount(USD: 100, EUR: 0)]
        def requests = [
                'send outside'         : [send: money(alice, BOB_OUTSIDE, 40, 1)],
                'send to a customer'   : [send: money(alice, bob, 40, 1)],
                'payment'              : [pay: payment(alice, bob, 40, 1)],
                'payment by another'   : [pay: payment(bob, alice, 40, 1)],
                'delivery by a bank'   : [deliver: delivery(40)],
                'larger delivery'      : [deliver: delivery(500)],
                'delivery to a customer': [deliver: delivery(40, 'USD', '')],
                'return'               : [return: Return.defaultInstance],
                'return by a bank'     : [return: Return.newBuilder().setAfterDeliver(true).build()]]
        assert earlier.every { record(requests[it]).outcome == OUTCOME_RECORDED }
        def before = [balance(alice), balance(bob), balance(bob, 'EUR'), recorded()]

        when:
        def answer = record(requests[request])

        then:
        answer.outcome == OUTCOME_ERROR
        [balance(alice), balance(bob), balance(bob, 'EUR'), recorded()] == before
        refusals() == 0

        and: 'each earlier one still gets its first answer'
        earlier.every { record(requests[it]).outcome == OUTCOME_RECORDED }

        where:
        earlier                                                   | request
        []                                                        | 'delivery by a bank'
        []                                                        | 'return'
        []                                                        | 'return by a bank'
        ['send outside']                                          | 'return by a bank'
        ['send outside']                                          | 'delivery to a customer'
        ['send outside']                                          | 'larger delivery'
        ['send outside']                                          | 'payment'
        ['send outside']                                          | 'payment by another'
        ['send outside', 'return']                                | 'delivery by a bank'
        ['send outside', 'return']                                | 'return by a bank'
        ['send outside', 'return']                                | 'payment'
        ['send outside', 'delivery by a bank']                    | 'return'
        ['send outside', 'delivery by a bank']                    | 'payment'
        ['send outside', 'delivery by a bank', 'return by a bank'] | 'return'
        ['send to a customer']                                    | 'delivery by a bank'
        ['send to a customer', 'delivery to a customer']          | 'return'
        ['send to a customer', 'delivery to a customer']          | 'return by a bank'
        ['send to a customer', 'return']                          | 'delivery to a customer'
        ['payment']                                               | 'send outside'
        ['payment']                                               | 'return'
        ['payment']                                               | 'delivery to a customer'
    }

    def "a delivery and a return at once, 10 times each: only one of the two is recorded"() {
        given:
        def alice = newAccount(USD: 100)
        record(send: money(alice, BOB_OUTSIDE, 40, 1))

        when:
        def answers = atOnce(20) { index -> index % 2 ? deliver() : giveBack() }

        then:
        answers.count { it.outcome == OUTCOME_RECORDED } == 10
        balance(alice) == 59 || balance(alice) == 100
    }

    def "a return that comes together with its send never says that the account is unknown"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        def reasons = atOnce(20) { index -> (index % 2 ? record(send: money(alice, BOB_OUTSIDE, 40)) : giveBack()).reason }

        then:
        !(REASON_UNKNOWN_ACCOUNT in reasons)
        giveBack().outcome == OUTCOME_RECORDED
        balance(alice) == 100
    }

    def "a send and a payment at once, 10 times each: the money is taken once"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        when:
        atOnce(20) { index -> index % 2 ? record(send: money(alice, BOB_OUTSIDE, 40)) : record(pay: payment(alice, bob, 40)) }

        then:
        recorded().size() == 1
        balance(alice) == 60
    }

    def "a send and a payment of one transfer at once, in two currencies: only one of them takes money"() {
        given:
        def (alice, bob) = [newAccount(USD: 1000, EUR: 1000), newAccount(EUR: 0)]

        expect:
        (1..20).every { number ->
            transfer = "currencies_${alice}_$number"
            def requests = [
                    request(send: money(alice, BOB_OUTSIDE, 10)),
                    request(pay: payment(alice, bob, 10, 0, 10, 'EUR').toBuilder().setSenderCurrency('EUR').build())]
            def answers = atOnce(2) { index -> send(requests[index]) }
            answers*.outcome.toSet() == [OUTCOME_RECORDED, OUTCOME_ERROR].toSet() && recorded().size() == 1
        }
    }

    def "two senders for one transfer at once, one without money: it is recorded or refused, and never both"() {
        given:
        def (rich, poor) = [newAccount(USD: 1000), newAccount(USD: 0)]

        expect:
        (1..20).every { number ->
            transfer = "senders_${rich}_$number"
            def requests = [request(send: money(rich, BOB_OUTSIDE, 10)), request(send: money(poor, BOB_OUTSIDE, 10))]
            atOnce(2) { index -> send(requests[index]) }
            recorded().size() + refusals() == 1
        }
    }

    def "one transfer cannot use what another one has in transit"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        record(send: money(alice, bob, 40))
        transfer = "${transfer}b"

        expect:
        giveBack().reason == REASON_INVALID_REQUEST
        deliver(40, 'USD', '').reason == REASON_INVALID_REQUEST
        balance(alice) == 60
    }

    def "many unknown accounts do not fill the log"() {
        when:
        def ids = (1..1000).collect { new AccountBalanceId("account_$it", Currency.USD) } as Set

        then:
        new UnknownAccountException(ids).message.size() < 400
    }

    def "a wrong value cannot start a new log line or fill the log"() {
        when:
        def message = new InvalidLedgerRequestException(InvalidLedgerRequestException.Field.CLIENT_ID, 'a\nb' + 'x' * 5000).message

        then:
        message.contains('a?bx')
        message.size() < 200
    }

    def "a send with #problem gets an answer, and nothing changes"() {
        given:
        def alice = newAccount(USD: 100, JPY: 100)

        when:
        def answer = record(send: money(alice, BOB_OUTSIDE, 40, 1).toBuilder().tap(change).build())

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_INVALID_REQUEST
        balance(alice) == 100
        recorded() == []

        where:
        problem                             | change
        'no sender'                         | { it.clearSenderAccountId() }
        'no receiver'                       | { it.clearReceiver() }
        'a receiver without an id'          | { it.setReceiverAccountId('').clearPayingBank() }
        'the sender as the receiver'        | { it.setReceiverAccountId(it.senderAccountId).clearPayingBank() }
        'a bank to pay a customer'          | { it.setReceiverAccountId('acc_1') }
        'no bank to pay someone outside'    | { it.clearPayingBank() }
        'a paying bank that we do not have' | { it.setPayingBank('OTHER') }
        'a receiver without a name'         | { it.receiverOutsideBuilder.setName(' ') }
        'a name that is too long'           | { it.receiverOutsideBuilder.setName('x' * 141) }
        'a receiver without a bank'         | { it.receiverOutsideBuilder.clearBank() }
        'a receiver without an account'     | { it.receiverOutsideBuilder.clearAccountNumber() }
        'an account number that is a text'  | { it.receiverOutsideBuilder.setAccountNumber('bob@example.com') }
        'an unknown currency'               | { it.setSenderCurrency('XXX') }
        'no currency for the receiver'      | { it.clearReceiverCurrency() }
        'no amount'                         | { it.clearSentAmount() }
        'no fee, not even zero'             | { it.clearFee() }
        'an amount of zero'                 | { it.setSentAmount('0') }
        'a negative amount'                 | { it.setSentAmount('-40') }
        'a negative fee'                    | { it.setFee('-1') }
        'an amount that is not a number'    | { it.setSentAmount('forty') }
        'an amount with a huge exponent'    | { it.setSentAmount('1E+999999999') }
        'more digits than the tables hold'  | { it.setSentAmount('1' * 17) }
        'half a cent'                       | { it.setSentAmount('40.005') }
    }

    def "a payment with #problem gets an answer, and nothing changes"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0, JPY: 0)]

        when:
        def answer = record(pay: payment(alice, bob, 40, 1).toBuilder().tap(change).build())

        then:
        answer.reason == REASON_INVALID_REQUEST
        balance(alice) == 100

        where:
        problem                               | change
        'no receiver'                         | { it.clearReceiverAccountId() }
        'the sender as the receiver'          | { it.setReceiverAccountId(it.senderAccountId) }
        'another amount in the same currency' | { it.setReceivedAmount('39') }
        'half a yen'                          | { it.setReceiverCurrency('JPY').setReceivedAmount('0.5') }
        'nothing to receive'                  | { it.setReceivedAmount('0') }
    }

    def "a delivery with #problem gets an answer, and nothing changes"() {
        given:
        record(send: money(newAccount(USD: 100), BOB_OUTSIDE, 40, 0, 'EUR'))

        expect:
        deliver(received, currency, bank).reason == REASON_INVALID_REQUEST
        recorded().size() == 1

        where:
        problem                     | received | currency | bank
        'a bank that we do not have' | 36.8    | 'EUR'    | 'OTHER'
        'no amount'                 | ''       | 'EUR'    | 'PARTNER'
        'no money'                  | 0        | 'EUR'    | 'PARTNER'
        'no currency'               | 36.8     | ''       | 'PARTNER'
        'another currency than the send' | 54  | 'CAD'    | 'PARTNER'
        'the currency of the sender' | 40      | 'USD'    | 'PARTNER'
        'another bank than the send' | 36.8    | 'EUR'    | 'NORTH'
        'no bank'                   | 36.8     | 'EUR'    | ''
    }

    def "a request with #problem is an invalid request"() {
        given:
        transfer = id

        expect:
        send(request(asked).toBuilder().setProduct(product).build()).reason == REASON_INVALID_REQUEST

        where:
        problem             | product    | id         | asked
        'no client id'      | 'TRANSFER' | ''         | [return: Return.defaultInstance]
        'a client id of 65' | 'TRANSFER' | 'x' * 65   | [return: Return.defaultInstance]
        'a zero byte'       | 'TRANSFER' | 'a\u0000b' | [return: Return.defaultInstance]
        'nothing to do'     | 'TRANSFER' | 'none'     | [:]
        'no product'        | ''         | 'some'     | [return: Return.defaultInstance]
        'an unknown product' | 'OTHER'   | 'some'     | [return: Return.defaultInstance]
    }

    def "20 of the same #what at once are recorded once"() {
        given:
        def alice = newAccount(USD: 1000)
        def first = money(alice, BOB_OUTSIDE, 40, 0, 'EUR')
        def second = delivery(36.8, 'EUR')
        what == 'delivery' && record(send: first)

        when:
        def answers = atOnce(20) { what == 'send' ? record(send: first) : record(deliver: second) }

        then:
        answers.every { it.outcome == OUTCOME_RECORDED }
        balance(alice) == 960
        recorded().size() == transactions

        where:
        what       || transactions
        'send'     || 1
        'delivery' || 3
    }

    def "of 20 different payments at once, only those that the money covers are recorded"() {
        given:
        def alice = newAccount(USD: 100)
        def requests = (1..20).collect { number ->
            transfer = "many_${alice}_$number"
            request(send: money(alice, BOB_OUTSIDE, 30))
        }

        when:
        def answers = atOnce(20) { index -> send(requests[index]).outcome }

        then:
        answers.count(OUTCOME_RECORDED) == 3
        answers.count(OUTCOME_REFUSED) == 17
        balance(alice) == 10
    }

    def "payments in opposite directions at once are all recorded"() {
        given:
        def (alice, bob) = [newAccount(USD: 1000), newAccount(USD: 1000)]
        def requests = (0..19).collect { number ->
            transfer = "cross_${alice}_$number"
            request(pay: number % 2 ? payment(alice, bob, 10) : payment(bob, alice, 10))
        }

        when:
        def answers = atOnce(20) { index -> send(requests[index]).outcome }

        then:
        answers.every { it == OUTCOME_RECORDED }
        balance(alice) == 1000
        balance(bob) == 1000
    }

    def "a call that the ledger cannot carry out fails, so the caller asks again"() {
        given: 'a balance row that another transaction has locked for longer than a request waits'
        def alice = newAccount(USD: 100)
        def lock = dataSource.connection
        lock.autoCommit = false
        lock.createStatement().execute("SELECT * FROM balances WHERE account_id = '$alice' FOR UPDATE")

        when:
        ledger.record(request(send: money(alice, BOB_OUTSIDE, 40)))

        then:
        thrown(StatusRuntimeException)

        when:
        lock.rollback()

        then:
        record(send: money(alice, BOB_OUTSIDE, 40)).outcome == OUTCOME_RECORDED

        cleanup:
        lock.close()
    }

    /** Account, signed amount, currency, the other one by name or else by id, and description. */
    private List<List> entries() {
        jdbc.sql("""
                SELECT e.account_id, e.amount, e.currency, COALESCE(other.name, other.id), e.description
                FROM ledger_entries e JOIN ledger_transactions t ON t.id = e.ledger_transaction_id
                JOIN accounts other ON other.id = e.other_account_id
                WHERE t.client_id = ? ORDER BY e.id""")
                .param(transfer)
                .query { row, number ->
                    [row.getString(1), row.getBigDecimal(2).stripTrailingZeros(), row.getString(3), row.getString(4), row.getString(5)]
                }.list()
    }
}
