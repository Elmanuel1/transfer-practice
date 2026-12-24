package com.example.ledger

import com.example.ledger.exception.DifferentAmountsException
import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.LedgerChangedException
import com.example.ledger.exception.RequestOutOfOrderException
import com.example.ledger.exception.UnknownAccountException
import com.example.ledger.exception.WriterLockLostException
import com.example.ledger.models.ledger.LedgerAnswer
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.models.ledger.Payment
import com.example.ledger.models.ledger.Receiver
import com.example.transfers.database.Database
import com.example.transfers.exception.OpenTransactionException
import com.example.transfers.models.accountbalance.AccountBalanceId
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.currency.Currency
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.ConnectionProxy
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.SingleConnectionDataSource

import java.sql.SQLWarning
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Consumer
import java.util.function.Function

/** Groups that are chosen here, and writers that save at the same time, as after a mistake with the lock. */
class RecordAllSpec extends LedgerSpecification {

    static final LedgerAnswer RECORDED = new LedgerAnswer.Recorded()

    // Opened when a test first needs them: PostgreSQL ends the connection of a writer that is idle for 10 seconds.
    Map<Integer, TestWriter> writers = new ConcurrentHashMap<Integer, TestWriter>().withDefault { new TestWriter(it + 1) }

    def cleanup() {
        writers.values()*.close()
        booksAreRight()
    }

    def "a group with a repeat, a refusal and three wrong requests: each gets its own answer, and the rest is saved"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def earlier = hold('earlier', alice, 10)
        saved(earlier)

        when:
        def answers = saved(
                earlier,
                hold('new', alice, 40),
                hold('too_much', alice, 51),
                hold('earlier', alice, 11),
                hold('nobody', 'acc_nobody', 1),
                new LedgerRequest.Post(id('nothing')),
                pay('last', alice, bob, 50))

        then:
        answers[0, 1, 6].every { it == RECORDED }
        answers[2] instanceof LedgerAnswer.Refused
        answers[3].cause() instanceof DifferentAmountsException
        answers[4].cause() instanceof UnknownAccountException
        answers[5].cause() instanceof RequestOutOfOrderException
        balance(alice) == [50, 50]
        balance(bob) == [50, 0]
        idsOf('too_much', 'refused_transactions') == ['HOLD']
        ['too_much', 'nobody', 'nothing'].every { idsOf(it) == [] }
    }

    def "money that arrives can be spent later in the same group, and not earlier"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        when:
        def answers = saved(pay('early', bob, alice, 60), pay('arrives', alice, bob, 100), pay('late', bob, alice, 60))

        then:
        answers[0] instanceof LedgerAnswer.Refused
        answers[1, 2].every { it == RECORDED }
        balance(alice) == [60, 0]
        balance(bob) == [40, 0]
    }

    def "one transfer can go through all its steps in one group, and each can be repeated in it"() {
        given:
        def alice = newAccount(USD: 100)
        def steps = [hold('all', alice, 40), new LedgerRequest.Post(id('all')), new LedgerRequest.Reverse(id('all'))]

        expect:
        saved(*(steps + steps)).every { it == RECORDED }
        idsOf('all') == ['HOLD', 'POST', 'REVERSE']
        balance(alice) == [100, 0]
    }

    def "a refusal holds for the rest of the group"() {
        given:
        def (alice, bob) = [newAccount(USD: 10), newAccount(USD: 100)]

        when:
        def answers = saved(hold('refused', alice, 40), pay('money', bob, alice, 100), hold('refused', alice, 40))

        then:
        answers[0] == answers[2]
        answers[0] instanceof LedgerAnswer.Refused
        balance(alice) == [110, 0]
        idsOf('refused', 'refused_transactions') == ['HOLD']
    }

    def "a group of 500 is saved at once"() {
        given:
        def (alice, bob) = [newAccount(USD: 1000), newAccount(USD: 0)]

        expect:
        saved(*(1..500).collect { pay("many_$it", alice, bob, 1) }).every { it == RECORDED }
        balance(alice) == [500, 0]
        balance(bob) == [500, 0]
    }

    def "nothing of a group is saved when a balance #changes while it is worked out"() {
        given: 'someone else has changed the balance, and has not committed yet'
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def other = dataSource.connection
        other.autoCommit = false
        other.createStatement().execute("UPDATE balances SET $change WHERE account_id = '$alice'")

        when: 'the group has read the old balance, and waits for the row'
        def group = CompletableFuture.supplyAsync { saved(pay('fine', bob, alice, 0.01), hold('changed', alice, amount)) }
        waitingForARow()
        other.commit()
        group.get()

        then:
        def failed = thrown(java.util.concurrent.ExecutionException)
        failed.cause instanceof LedgerChangedException
        idsOf('changed') + idsOf('changed', 'refused_transactions') + idsOf('fine', 'refused_transactions') == []

        when: 'the change is undone, so that the books are right again'
        jdbc.sql('UPDATE balances SET posted_balance = starting_balance WHERE account_id = ?').param(alice).update()

        then:
        balance(alice) == [100, 0]

        cleanup:
        other.close()

        where:
        changes              | change                                    | amount
        'to record on'       | 'posted_balance = posted_balance - 1'     | 40
        'to refuse for'      | 'posted_balance = posted_balance + 1000'  | 400
    }

    def "two writers at once give each payment one answer for good, although nothing stops the second one"() {
        given: 'money for some of the payments, and no lock that the two share'
        def alice = newAccount(USD: 500)
        def both = [writers[0], writers[1]]

        when:
        def answers = (1..30).collect { round ->
            def names = (1..10).collect { "round_${round}_$it" }
            atOnce(2) { index -> again(both[index], names.collect { hold(it, alice, 3) }) }
        }

        then:
        answers.every { it[0] == it[1] }
        def kept = jdbc.sql("SELECT count(*) FROM ledger_transactions WHERE transfer_id LIKE :mine").param('mine', "${transfer}_round%").query(Integer).single()
        def refused = jdbc.sql("SELECT count(*) FROM refused_transactions WHERE transfer_id LIKE :mine").param('mine', "${transfer}_round%").query(Integer).single()
        kept == 166
        refused == 300 - 166
        balance(alice) == [500, 498]
    }

    def "a payment that another writer records in the middle of a save is not refused"() {
        given: 'the save cannot read the balance yet'
        def alice = newAccount(USD: 100)
        def other = dataSource.connection
        other.autoCommit = false
        other.createStatement().execute('LOCK TABLE balances IN ACCESS EXCLUSIVE MODE')
        def save = CompletableFuture.supplyAsync { saved(hold('both', alice, 70)) }
        waitingForARow()

        when: 'the other one records the same payment, and too little is left for a second one'
        other.createStatement().execute("""
                UPDATE balances SET held_amount = 70 WHERE account_id = '$alice';
                INSERT INTO ledger_transactions (id, transfer_id, kind) VALUES ('${id('both')}:HOLD', '${id('both')}', 'HOLD');
                INSERT INTO ledger_entries (ledger_transaction_id, account_id, amount, currency)
                VALUES ('${id('both')}:HOLD', '$alice', -70, 'USD'), ('${id('both')}:HOLD', 'bank_clearing_PARTNER_USD', 70, 'USD')""")
        other.commit()

        then:
        save.get() == [RECORDED]
        idsOf('both', 'refused_transactions') == []

        cleanup:
        other.close()
    }

    def "the second payment of a customer needs no read of the balance, and a new balance by hand is seen after one failed save"() {
        given:
        def alice = newAccount(USD: 100)
        saved(hold('first', alice, 40))

        expect:
        writers[0].cached.of([dollarsOf(alice)] as Set)*.held() == [40.0]

        when: 'someone changes the balance by hand'
        jdbc.sql('UPDATE balances SET starting_balance = 200, posted_balance = 200 WHERE account_id = ?').param(alice).update()
        saved(hold('second', alice, 100))

        then:
        thrown(LedgerChangedException)
        writers[0].cached.of([dollarsOf(alice)] as Set) == []

        expect:
        saved(hold('second', alice, 100)) == [RECORDED]
        balance(alice) == [200, 140]
    }

    def "a payment that does not fit in a balance that is cached wrongly is recorded with the right one"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 9999999999999900)]
        saved(pay('first', alice, bob, 1))
        jdbc.sql("UPDATE balances SET starting_balance = 99, posted_balance = 100 WHERE account_id = '$bob'").update()

        expect:
        again(writers[0], [pay('second', alice, bob, 99)]) == [RECORDED]
        balance(bob) == [199, 0]
    }

    def "a balance that is cached wrongly refuses nobody"() {
        given:
        def alice = newAccount(USD: 10)
        saved(hold('first', alice, 1))
        jdbc.sql('UPDATE balances SET starting_balance = 500, posted_balance = 500 WHERE account_id = ?').param(alice).update()

        when:
        saved(hold('second', alice, 100))

        then:
        thrown(LedgerChangedException)
        saved(hold('second', alice, 100)) == [RECORDED]
    }

    def "a balance that would not fit in the table is a wrong request, and the rest is saved"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 9999999999999999.0)]

        when:
        def answers = saved(pay('large', alice, bob, 1), hold('fine', alice, 40))

        then:
        answers[0].cause() instanceof InvalidLedgerRequestException
        answers[1] == RECORDED
        balance(alice) == [100, 40]
    }

    def "a group cannot be saved inside a transaction that could still be undone"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        new Database(new DataSourceTransactionManager(writers[0].connection)).inTransaction({ tx ->
            saved(hold('inside', alice, 40))
        } as Consumer)

        then:
        thrown(OpenTransactionException)
        idsOf('inside') == []
    }

    def "a group sees what others commit, whatever the default of the database"() {
        given:
        def one = new SingleConnectionDataSource(POSTGRES.getJdbcUrl('postgres', 'postgres'), true)
        def client = JdbcClient.create(one)
        client.sql("SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL REPEATABLE READ").update()
        def isolation = { client.sql('SHOW transaction_isolation').query(String).single() }

        expect:
        isolation() == 'repeatable read'
        new Database(new DataSourceTransactionManager(one)).inTransaction({ isolation() } as Function) == 'read committed'

        cleanup:
        one.destroy()
    }

    def "two groups at once for the same transfers save each of them once: #first.simpleName and #second.simpleName"() {
        given:
        def alice = newAccount(USD: 1000)
        def names = (1..20).collect { "both_$it".toString() }
        saved(*names.collect { hold(it, alice, 10) })
        saved(*names.collect { new LedgerRequest.Post(id(it)) }.findAll { first == LedgerRequest.Reverse })

        when: 'the second has them in the other order'
        def groups = [names.collect { first.newInstance(id(it)) }, names.reverse().collect { second.newInstance(id(it)) }]
        def both = [writers[0], writers[1]]
        atOnce(2) { index -> again(both[index], groups[index]) }

        then:
        names.every { idsOf(it).size() == steps }

        where:
        first                 | second                || steps
        LedgerRequest.Post    | LedgerRequest.Cancel  || 2
        LedgerRequest.Post    | LedgerRequest.Post    || 2
        LedgerRequest.Reverse | LedgerRequest.Reverse || 3
    }

    def "groups at once that spend the same money, or pay each other, take no more than there is"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 100)]
        def all = (0..5).collect { writers[it] }

        when:
        def answers = atOnce(6) { index ->
            again(all[index], (1..10).collect { index % 2 ? pay("a_${index}_$it", alice, bob, 7) : pay("b_${index}_$it", bob, alice, 7) })
        }.flatten()

        then:
        answers.every { it == RECORDED || it instanceof LedgerAnswer.Refused }
        balance(alice)[0] + balance(bob)[0] == 200
        balance(alice)[0] >= 0 && balance(bob)[0] >= 0
    }

    def "a save on a connection without the lock is refused, while another connection has it"() {
        given: 'as behind a pooler, which gave this writer another connection'
        def alice = newAccount(USD: 100)
        def writer = new TestWriter(100)
        JdbcClient.create(writer.connection).sql('SELECT pg_advisory_unlock(100)').query(Boolean).single()
        def other = dataSource.connection
        other.createStatement().execute('SELECT pg_advisory_lock(100)')

        when:
        writer.save([hold('refused', alice, 40)])

        then:
        def lost = thrown(WriterLockLostException)
        lost.message.contains('ANOTHER_CONNECTION_HAS_THE_LOCK')
        idsOf('refused') == []

        when: 'it stays lost, also when the other one is gone'
        other.close()

        then:
        !writer.lock.isHeld()

        cleanup:
        other.close()
        writer.close()
    }

    def "a commit with the warning #code is not an answer, and the log can say why"() {
        given: 'a trigger that gives the warning when the commit has begun'
        def table = "warned_${UUID.randomUUID().toString().replace('-', '')}".toString()
        jdbc.sql("CREATE TABLE $table (id INT)".toString()).update()
        jdbc.sql("""CREATE FUNCTION ${table}_warn() RETURNS trigger LANGUAGE plpgsql AS
                    'BEGIN RAISE WARNING USING ERRCODE = ''$code'', MESSAGE = ''from the commit''; RETURN NULL; END'""".toString()).update()
        jdbc.sql("""CREATE CONSTRAINT TRIGGER warn AFTER INSERT ON $table DEFERRABLE INITIALLY DEFERRED
                    FOR EACH ROW EXECUTE FUNCTION ${table}_warn()""".toString()).update()
        def writer = new TestWriter(5)

        when:
        writer.lock.commit { JdbcClient.create(writer.connection).sql("INSERT INTO $table VALUES (1)".toString()).update() }

        then:
        def lost = thrown(WriterLockLostException)
        lost.message.contains(reason)
        lost.cause.message == 'from the commit'
        !writer.lock.held

        cleanup:
        writer?.close()
        jdbc.sql("DROP TABLE IF EXISTS $table".toString()).update()
        jdbc.sql("DROP FUNCTION IF EXISTS ${table}_warn()".toString()).update()

        where:
        code    | reason
        '01000' | 'MAYBE_NOT_ON_THE_STANDBY'
        '01234' | 'UNKNOWN_COMMIT_WARNING'
    }

    def "a warning from before the commit does not count"() {
        given:
        def alice = newAccount(USD: 100)
        (writers[0].connection.connection as ConnectionProxy).targetConnection.addWarning(new SQLWarning('an old one'))

        expect:
        saved(hold('warned', alice, 40)) == [RECORDED]
    }

    private static AccountBalanceId dollarsOf(String account) {
        new AccountBalanceId(account, Currency.USD)
    }

    private String id(String name) {
        "${transfer}_$name"
    }

    private LedgerRequest hold(String name, String sender, Object amount) {
        new LedgerRequest.Hold(id(name), dollars(sender, new Receiver.AtBank(Bank.PARTNER), amount))
    }

    private LedgerRequest pay(String name, String sender, String receiver, Object amount) {
        new LedgerRequest.Pay(id(name), dollars(sender, new Receiver.Customer(receiver), amount))
    }

    private static Payment dollars(String sender, Receiver receiver, Object amount) {
        new Payment(sender, amount as BigDecimal, 0.0, Currency.USD, receiver, amount as BigDecimal, Currency.USD)
    }

    private List<LedgerAnswer> saved(LedgerRequest... requests) {
        writers[0].save(requests.toList())
    }

    private List<LedgerAnswer> again(TestWriter writer, List<LedgerRequest> requests) {
        for (int attempt = 1; ; attempt++) {
            try {
                return writer.save(requests)
            } catch (LedgerChangedException | ConcurrencyFailureException | DataIntegrityViolationException failed) {
                if (attempt == 100) {
                    throw failed
                }
            }
        }
    }

    private List<String> idsOf(String name, String table = 'ledger_transactions') {
        jdbc.sql("SELECT id FROM $table WHERE transfer_id = ? ORDER BY id").param(id(name)).query(String).list()
                .collect { it - "${id(name)}:" }
    }

}
