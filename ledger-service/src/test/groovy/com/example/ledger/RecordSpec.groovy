package com.example.ledger

import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.UnknownAccountException
import com.example.ledger.generated.Entry
import com.example.ledger.generated.RecordRequest
import com.example.ledger.generated.Transaction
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

    def "a hold sets the money aside, and #last leaves #balance"() {
        given:
        def alice = newAccount(USD: 100)

        expect:
        record(hold((alice): -40, (BANK): 40)).outcome == OUTCOME_RECORDED
        this.balance(alice) == [100, 40]

        when:
        def answers = requests.collect { kind, parent, sign ->
            record(transaction(kind, parent, [(alice): 40 * sign, (BANK): -40 * sign])).outcome
        }

        then:
        answers.every { it == OUTCOME_RECORDED }
        this.balance(alice) == balance

        where:
        last      | requests                                              || balance
        'POST'    | [['POST', 'HOLD', -1]]                             || [60, 0]
        'CANCEL'  | [['CANCEL', 'HOLD', 1]]                            || [100, 0]
        'REVERSE' | [['POST', 'HOLD', -1], ['REVERSE', 'POST', 1]]     || [100, 0]
    }

    def "money moves between two customers at once"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        expect:
        record(transaction('MOVE', null, [(alice): -40, (bob): 39, fee_income_USD: 1])).outcome == OUTCOME_RECORDED
        balance(alice) == [60, 0]
        balance(bob) == [39, 0]
    }

    def "a request can release a hold and spend the same money"() {
        given:
        def (alice, bob) = [newAccount(USD: 40), newAccount(USD: 0)]
        record(hold((alice): -40, in_transit_USD: 40))

        expect:
        record(transaction('CANCEL', 'HOLD', [(alice): 40, in_transit_USD: -40]),
                transaction('MOVE', null, [(alice): -40, (bob): 40])).outcome == OUTCOME_RECORDED
        balance(alice) == [0, 0]
        balance(bob) == [40, 0]
    }

    def "a request in two currencies is recorded together"() {
        given:
        def alice = newAccount(USD: 100)

        expect:
        record(hold((alice): -40, exchange_USD: 40),
                transaction('HOLD', null, [exchange_EUR: -36.8, bank_clearing_PARTNER_EUR: 36.8], 'EUR')).outcome == OUTCOME_RECORDED
        recorded() == ['HOLD', 'HOLD:EUR']
    }

    def "a repeat gets the first answer and changes nothing, also with its entries in another order"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -40, (BANK): 40))

        expect:
        record(hold((alice): -40, (BANK): 40)).outcome == OUTCOME_RECORDED
        record(hold((BANK): '40.00', (alice): '-40.00')).outcome == OUTCOME_RECORDED
        balance(alice) == [100, 40]
    }

    def "a repeated hold is still recorded after the balance changed"() {
        given:
        def alice = newAccount(USD: 40)
        record(hold((alice): -40, (BANK): 40))
        record(transaction('POST', 'HOLD', [(alice): -40, (BANK): 40]))

        expect:
        record(hold((alice): -40, (BANK): 40)).outcome == OUTCOME_RECORDED
        balance(alice) == [0, 0]
    }

    def "a refusal stays, also when the money arrives later"() {
        given:
        def alice = newAccount(USD: 39.99)

        when:
        def first = record(hold((alice): -40, (BANK): 40))
        jdbc.sql('UPDATE balances SET starting_balance = 500, posted_balance = 500 WHERE account_id = ?').param(alice).update()
        def second = record(hold((alice): -40, (BANK): 40))

        then:
        [first, second].every { it.outcome == OUTCOME_REFUSED && it.reason == REASON_INSUFFICIENT_FUNDS }
        recorded() == []
        balance(alice) == [500, 0]
    }

    def "held money cannot be spent"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -60, (BANK): 60))
        transfer = "${transfer}b"

        expect:
        record(hold((alice): -41, (BANK): 41)).reason == REASON_INSUFFICIENT_FUNDS
        balance(alice) == [100, 60]
    }

    def "the same request with other amounts is an error"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -40, (BANK): 40))

        when:
        def answer = record(hold((alice): -41, (BANK): 41))

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_DIFFERENT_AMOUNTS
        balance(alice) == [100, 40]
    }

    def "#who is an unknown account"() {
        given:
        def alice = newAccount(USD: 100)
        def request = account ? hold((alice): -40, (account): 40)
                : transaction('MOVE', null, [(alice): -40, (newAccount(EUR: 5)): 40])

        when:
        def answer = record(request)

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_UNKNOWN_ACCOUNT
        balance(alice) == [100, 0]
        recorded() == []

        where:
        who                                       | account
        'an id that nobody has'                    | 'nobody'
        'a customer without a balance in dollars'  | null
    }

    def "euros cannot be recorded on our dollar account"() {
        when:
        def answer = record(transaction('HOLD', null, [exchange_USD: -40, in_transit_EUR: 40], 'EUR'))

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_UNKNOWN_ACCOUNT
        recorded() == []
    }

    def "a request that fails halfway leaves nothing behind"() {
        given:
        def alice = newAccount(USD: 100)

        when: 'the balance is changed and the hold inserted before the tables refuse the second transaction'
        def answer = record(hold((alice): -40, (BANK): 40),
                transaction('REVERSE', 'HOLD', [(alice): 40, (BANK): -40]))

        then:
        answer.reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 0]
        recorded() == []

        and: 'so the right request still works'
        record(hold((alice): -40, (BANK): 40)).outcome == OUTCOME_RECORDED
    }

    def "a hold cannot be #second after #first"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -40, (BANK): 40))
        record(transaction(first, 'HOLD', [(alice): firstAmount, (BANK): -firstAmount]))
        def before = balance(alice)

        expect:
        record(transaction(second, 'HOLD', [(alice): -firstAmount, (BANK): firstAmount])).reason == REASON_INVALID_REQUEST
        balance(alice) == before

        where:
        first    | firstAmount | second
        'POST'   | -40         | 'CANCEL'
        'CANCEL' | 40          | 'POST'
    }

    def "a #kind of #amount cannot follow a hold of 40, also when another transfer holds money"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -40, (BANK): 40))
        def first = transfer
        transfer = "${first}b"
        record(hold((alice): -60, (BANK): 60))
        transfer = first

        expect:
        record(transaction(kind, 'HOLD', [(alice): amount, (BANK): -amount])).reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 100]

        where:
        kind     | amount
        'POST'   | -41
        'POST'   | -39
        'POST'   | 40
        'CANCEL' | 41
        'CANCEL' | 30
        'CANCEL' | -40
    }

    def "a hold with a plus sign cannot free money held for another transfer, whatever the balance"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -60, (BANK): 60))
        def bob = newAccount(USD: 0)
        transfer = "${transfer}b"

        expect:
        record(hold((alice): 40, (BANK): -40)).reason == REASON_INVALID_REQUEST
        record(hold((alice): 40, (bob): -40)).reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 60]
    }

    def "a refused request stays refused, also with other amounts"() {
        given:
        def alice = newAccount(USD: 39.99)
        record(hold((alice): -40, (BANK): 40))

        expect:
        record(hold((alice): -30, (BANK): 30)).reason == REASON_INSUFFICIENT_FUNDS
        balance(alice) == [39.99, 0]
    }

    def "a post and its reversal can come in one request, when the bank sends the money back early"() {
        given:
        def alice = newAccount(USD: 100)
        def dollars = [(alice): -41, exchange_USD: 40, fee_income_USD: 1]
        def euros = [exchange_EUR: -36.8, bank_clearing_PARTNER_EUR: 36.8]
        record(hold(dollars), transaction('HOLD', null, euros, 'EUR'))

        expect:
        record(transaction('POST', 'HOLD', dollars),
                transaction('POST', 'HOLD', euros, 'EUR'),
                transaction('REVERSE', 'POST', [(alice): 40, exchange_USD: -40]),
                transaction('REVERSE', 'POST', [exchange_EUR: 36.8, bank_clearing_PARTNER_EUR: -36.8], 'EUR')).outcome == OUTCOME_RECORDED
        balance(alice) == [99, 0]
    }

    def "many unknown accounts do not fill the log"() {
        when:
        def ids = (1..1000).collect { new AccountBalanceId("account_$it", Currency.USD) } as Set

        then:
        new UnknownAccountException(ids).message.size() < 400
    }

    def "a post cannot send the held money to another account"() {
        given:
        def alice = newAccount(USD: 100)
        record(hold((alice): -40, (BANK): 40))

        expect:
        record(transaction('POST', 'HOLD', [(alice): -40, fee_income_USD: 40])).reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 40]
    }

    def "a reversal can leave the fee with us, but gives back no more than was posted"() {
        given:
        def alice = newAccount(USD: 100)
        def money = [(alice): -41, (BANK): 40, fee_income_USD: 1]
        record(hold(money))
        record(transaction('POST', 'HOLD', money))

        expect:
        record(transaction('REVERSE', 'POST', [(alice): 42, (BANK): -42])).reason == REASON_INVALID_REQUEST
        record(transaction('REVERSE', 'POST', [(alice): -1, (BANK): 1])).reason == REASON_INVALID_REQUEST
        record(transaction('REVERSE', 'POST', [(alice): 40, (BANK): -40])).outcome == OUTCOME_RECORDED
        balance(alice) == [99, 0]
    }

    def "a request with #problem is not refused for too little money"() {
        given:
        def alice = newAccount(USD: 39.99)
        def request = parent ? transaction('POST', parent, [(alice): -40, (BANK): 40])
                : hold((alice): -40, (BANK): 40, fee_income_USD: 0)

        expect:
        record(parent == 'nothing' ? request.toBuilder().clearParentLedgerTransactionId().build() : request).reason == REASON_INVALID_REQUEST
        jdbc.sql('SELECT COUNT(*) FROM refused_transactions WHERE transfer_id = ?').param(transfer).query(Integer).single() == 0

        where:
        problem                          | parent
        'an amount of zero'              | null
        'a post that names no hold'      | 'nothing'
        'a post of a hold that is not there' | 'HOLD'
    }

    def "a request has at most 10 transactions, each with at most 100 entries"() {
        given:
        def many = (1..entries).collectMany { [entry('exchange_EUR', '-1'), entry('in_transit_EUR', '1')] }
        def requests = (1..transactions).collect { number ->
            Transaction.newBuilder().setId("$transfer:$number").setKindValue(1).setCurrency('EUR').addAllEntries(many).build()
        }

        expect:
        record(requests as Transaction[]).outcome == outcome

        where:
        transactions | entries || outcome
        10           | 1       || OUTCOME_RECORDED
        11           | 1       || OUTCOME_ERROR
        1            | 50      || OUTCOME_RECORDED
        1            | 51      || OUTCOME_ERROR
    }

    def "a wrong value cannot start a new log line or fill the log"() {
        when:
        def message = new InvalidLedgerRequestException(InvalidLedgerRequestException.Field.TRANSFER_ID, 'a\nb' + 'x' * 5000).message

        then:
        message.contains('a?bx')
        message.size() < 200
    }

    def "a request that finishes a hold is never refused for good"() {
        given:
        def (alice, bob) = [newAccount(USD: 40), newAccount(USD: 0)]
        record(hold((alice): -40, in_transit_USD: 40))
        def cancel = transaction('CANCEL', 'HOLD', [(alice): 40, in_transit_USD: -40])

        expect:
        record(cancel, transaction('MOVE', null, [(alice): -41, (bob): 41])).reason == REASON_INVALID_REQUEST
        record(cancel).outcome == OUTCOME_RECORDED
    }

    def "a request with #problem gets an answer, and nothing changes"() {
        given:
        def alice = newAccount(USD: 100, JPY: 100)
        def request = hold((alice): -40, (BANK): 40).toBuilder().tap(change).build()

        when:
        def answer = record(request)

        then:
        answer.outcome == OUTCOME_ERROR
        answer.reason == REASON_INVALID_REQUEST
        balance(alice) == [100, 0]
        recorded() == []

        where:
        problem                             | change
        'no id'                             | { it.clearId() }
        'no kind'                           | { it.clearKind() }
        'a kind that this version lacks'    | { it.setKindValue(99) }
        'an unknown currency'               | { it.setCurrency('XXX') }
        'no entries'                        | { it.clearEntries() }
        'entries that do not add up'        | { it.setEntries(1, entry(BANK, '39')) }
        'an amount that is not a number'    | { it.setEntries(1, entry(BANK, 'forty')) }
        'an amount with a huge exponent'    | { it.setEntries(1, entry(BANK, '1E+999999999')) }
        'more digits than the tables hold'  | { it.setEntries(1, entry(BANK, '1' * 17)) }
        'half a cent'                       | { it.setEntries(1, entry(BANK, '40.005')) }
        'half a yen'                        | { it.setCurrency('JPY').setEntries(0, entry(it.getEntries(0).accountId, '-0.5')).setEntries(1, entry(BANK, '0.5')) }
        'an amount of zero'                 | { it.addEntries(entry('fee_income_USD', '0')) }
        'an account without an id'          | { it.setEntries(1, entry('', '40')) }
        'a zero byte in an id'              | { it.setId('a\u0000b') }
        'a hold that has a parent'          | { it.setParentLedgerTransactionId('x') }
    }

    def "a request with #problem is an invalid request"() {
        given:
        transfer = id

        expect:
        record(transactions as Transaction[]).reason == REASON_INVALID_REQUEST

        where:
        problem                | id     | transactions
        'no transfer id'       | ''     | [Transaction.getDefaultInstance()]
        'no transactions'      | 'none' | []
        'the same id twice'    | 'two'  | [exchange('two:HOLD:EUR')] * 2
        'a transfer id of 65'  | 'x' * 65 | [exchange('long:HOLD:EUR')]
    }

    def "20 of the same hold at once are recorded once"() {
        given:
        def alice = newAccount(USD: 1000)

        when:
        def answers = atOnce(20) { record(hold((alice): -40, (BANK): 40)) }

        then:
        answers.every { it.outcome == OUTCOME_RECORDED }
        balance(alice) == [1000, 40]
        recorded() == ['HOLD']
    }

    def "20 of the same request without a customer's balance at once are recorded once"() {
        given:
        def payout = transaction('HOLD', null, [exchange_EUR: -36.8, bank_clearing_PARTNER_EUR: 36.8], 'EUR')

        when:
        def answers = atOnce(20) { record(payout) }

        then:
        answers.every { it.outcome == OUTCOME_RECORDED }
        recorded() == ['HOLD:EUR']
        jdbc.sql('SELECT COUNT(*) FROM ledger_entries WHERE ledger_transaction_id = ?').param("$transfer:HOLD:EUR".toString())
                .query(Integer).single() == 2
    }

    def "of 20 different holds at once, only those that the money covers are recorded"() {
        given:
        def alice = newAccount(USD: 100)
        def requests = (1..20).collect { number ->
            transfer = "many_${number}"
            request(hold((alice): -30, (BANK): 30))
        }

        when:
        def answers = atOnce(20) { index ->
            ledger.record(requests[index]).answer.outcome
        }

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
            def (from, to) = number % 2 ? [alice, bob] : [bob, alice]
            request(transaction('MOVE', null, [(from): -10, (to): 10]))
        }

        when:
        def answers = atOnce(20) { index ->
            ledger.record(requests[index]).answer.outcome
        }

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
        record(hold((alice): -40, (BANK): 40))

        then:
        thrown(StatusRuntimeException)

        when:
        lock.rollback()

        then:
        record(hold((alice): -40, (BANK): 40)).outcome == OUTCOME_RECORDED

        cleanup:
        lock.close()
    }

    private static Transaction exchange(String id) {
        Transaction.newBuilder().setId(id).setKindValue(1).setCurrency('EUR')
                .addEntries(entry('exchange_EUR', '-1')).addEntries(entry('in_transit_EUR', '1')).build()
    }

    private static Entry entry(String account, String amount) {
        Entry.newBuilder().setAccountId(account).setAmount(amount).build()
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
