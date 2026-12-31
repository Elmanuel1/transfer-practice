package com.example.ledger

import com.example.ledger.exception.DifferentAmountsException
import com.example.ledger.exception.InvalidLedgerRequestException
import com.example.ledger.exception.LedgerChangedException
import com.example.ledger.exception.RequestOutOfOrderException
import com.example.ledger.exception.UnknownAccountException
import com.example.ledger.exception.WriterLockLostException
import com.example.ledger.models.ledger.*
import com.example.transfers.database.Database
import com.example.transfers.database.PostgresServer
import com.example.transfers.exception.CommitNotConfirmedException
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

    static final OutsideAccount BOB = new OutsideAccount('Bob', 'Bobs bank', '0123456789')
    static final LedgerResult RECORDED = new LedgerResult.Recorded()

    // Opened when a test first needs them: PostgreSQL ends the connection of a writer that is idle for 10 seconds.
    Map<Integer, TestWriter> writers = new ConcurrentHashMap<Integer, TestWriter>().withDefault { new TestWriter(it + 1) }

    def cleanup() {
        writers.values()*.close()
        booksAreRight()
    }

    def "a group with a repeat, a refusal and three wrong requests: each gets its own answer, and the rest is saved"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def earlier = send('earlier', alice, 10)
        saved(earlier)

        when:
        def answers = saved(
                earlier,
                send('new', alice, 40),
                send('too_much', alice, 51),
                send('earlier', alice, 11),
                send('nobody', 'acc_nobody', 1),
                deliver('nothing', 1),
                pay('last', alice, bob, 50))

        then:
        answers[0, 1, 6].every { it == RECORDED }
        answers[2] instanceof LedgerResult.Refused
        answers[3].cause() instanceof DifferentAmountsException
        answers[4].cause() instanceof UnknownAccountException
        answers[5].cause() instanceof RequestOutOfOrderException
        balance(alice) == 0
        balance(bob) == 50
        refusals(id('too_much')) == 1
        ['too_much', 'nobody', 'nothing'].every { recorded(id(it)) == [] }
    }

    def "the statement that looks for earlier payments is closed, so PostgreSQL prepares it once and uses it again"() {
        given:
        def alice = newAccount(USD: 100)

        when: "more often than the 5 times after which the driver keeps a statement"
        10.times { saved(send("kept_$it", alice, 1)) }

        then:
        JdbcClient.create(writers[0].connection)
                .sql("SELECT count(*) FROM pg_prepared_statements WHERE statement LIKE '%JOIN ledger_entries debit%' AND statement NOT LIKE '%pg_prepared%'")
                .query(Integer).single() == 1
    }

    def "money that arrives can be spent later in the same group, and not earlier"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]

        when:
        def answers = saved(pay('early', bob, alice, 60), pay('arrives', alice, bob, 100), pay('late', bob, alice, 60))

        then:
        answers[0] instanceof LedgerResult.Refused
        answers[1, 2].every { it == RECORDED }
        balance(alice) == 60
        balance(bob) == 40
    }

    def "one transfer can go through all its steps in one group, and each can be repeated in it"() {
        given:
        def alice = newAccount(USD: 100)
        def steps = [send('all', alice, 40), deliver('all', 40), giveBack('all', true)]

        expect:
        saved(*(steps + steps)).every { it == RECORDED }
        recorded(id('all')).size() == 3
        balance(alice) == 100
    }

    def "a payment to a customer in another currency can be sent and delivered in one group"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(EUR: 0)]
        def sent = new LedgerRequest.Send(id('euros'), dollars(alice, 40), new Receiver.Customer(bob), Currency.EUR)
        def inDollars = new LedgerRequest.Deliver(id('euros'), new Amount(40.0, Currency.USD), Optional.empty())
        def inEuros = new LedgerRequest.Deliver(id('euros'), new Amount(36.8, Currency.EUR), Optional.empty())

        when:
        def answers = saved(sent, inDollars, inEuros)

        then:
        answers[0] == RECORDED
        (answers[1] as LedgerResult.WrongRequest).cause instanceof InvalidLedgerRequestException
        answers[2] == RECORDED
        balance(bob, 'EUR') == 36.8
    }

    def "a refusal holds for the rest of the group"() {
        given:
        def (alice, bob) = [newAccount(USD: 10), newAccount(USD: 100)]

        when:
        def answers = saved(send('refused', alice, 40), pay('money', bob, alice, 100), send('refused', alice, 40))

        then:
        answers[0] == answers[2]
        answers[0] instanceof LedgerResult.Refused
        balance(alice) == 110
        refusals(id('refused')) == 1
    }

    def "a group of 500 is saved at once"() {
        given:
        def (alice, bob) = [newAccount(USD: 1000), newAccount(USD: 0)]

        expect:
        saved(*(1..500).collect { pay("many_$it", alice, bob, 1) }).every { it == RECORDED }
        balance(alice) == 500
        balance(bob) == 500
    }

    def "nothing of a group is saved when a balance changes while it is worked out"() {
        given: 'someone else has changed the balance, and has not committed yet'
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 0)]
        def other = dataSource.connection
        other.autoCommit = false
        other.createStatement().execute("UPDATE balances SET balance = balance - 1 WHERE account_id = '$alice'")

        when: 'the group has read the old balance, and waits for the row'
        def group = CompletableFuture.supplyAsync { saved(pay('fine', bob, alice, 0.01), send('changed', alice, 40)) }
        waitingForARow()
        other.commit()
        group.get()

        then:
        def failed = thrown(java.util.concurrent.ExecutionException)
        failed.cause instanceof LedgerChangedException
        recorded(id('changed')) == []
        refusals(id('changed')) + refusals(id('fine')) == 0

        when: 'the change is undone, so that the books are right again'
        jdbc.sql('UPDATE balances SET balance = starting_balance WHERE account_id = ?').param(alice).update()

        then:
        balance(alice) == 100

        cleanup:
        other.close()
    }

    def "two writers at once give each payment one answer for good, although nothing stops the second one"() {
        given: 'money for some of the payments, and no lock that the two share'
        def alice = newAccount(USD: 500)
        def both = [writers[0], writers[1]]

        when:
        def answers = (1..30).collect { round ->
            def names = (1..10).collect { "round_${round}_$it" }
            atOnce(2) { index -> again(both[index], names.collect { send(it, alice, 3) }) }
        }

        then:
        answers.every { it[0] == it[1] }
        def kept = jdbc.sql("SELECT count(*) FROM ledger_transactions WHERE client_id LIKE :mine").param('mine', "${transfer}_round%").query(Integer).single()
        def refused = jdbc.sql("SELECT count(*) FROM refused_payments WHERE client_id LIKE :mine").param('mine', "${transfer}_round%").query(Integer).single()
        kept == 166
        refused == 300 - 166
        balance(alice) == 2
    }

    def "a payment that another writer records in the middle of a save is not refused"() {
        given: 'the save cannot read the balance yet'
        def alice = newAccount(USD: 100)
        def other = dataSource.connection
        other.autoCommit = false
        other.createStatement().execute('LOCK TABLE balances IN ACCESS EXCLUSIVE MODE')
        def save = CompletableFuture.supplyAsync { saved(send('both', alice, 70)) }
        waitingForARow()

        when: 'the other one records the same payment, and too little is left for a second one'
        other.createStatement().execute("""
                UPDATE balances SET balance = 30 WHERE account_id = '$alice';
                INSERT INTO accounts (id, kind, name, bank, account_number) VALUES ('outside_bob', 'OUTSIDE', '$BOB.name', '$BOB.bank', '$BOB.accountNumber')
                ON CONFLICT DO NOTHING;
                WITH sent AS (
                    INSERT INTO ledger_transactions (product, client_id, from_account_id, to_account_id, amount, currency, receiver_currency, paying_bank)
                    VALUES ('TRANSFER', '${id('both').id()}', '$alice', 'in_transit', 70, 'USD', 'USD', 'PARTNER') RETURNING id),
                bob AS (SELECT id FROM accounts WHERE name = '$BOB.name' AND bank = '$BOB.bank' AND account_number = '$BOB.accountNumber')
                INSERT INTO ledger_entries (ledger_transaction_id, account_id, other_account_id, description, amount, currency)
                SELECT sent.id, '$alice', bob.id, 'Sent', -70, 'USD' FROM sent, bob
                UNION ALL SELECT sent.id, 'in_transit', '$alice', 'Received', 70, 'USD' FROM sent""")
        other.commit()

        then:
        save.get() == [RECORDED]
        refusals(id('both')) == 0

        cleanup:
        other.close()
    }

    def "the second payment of a customer needs no read of the balance, and a new balance by hand is seen after one failed save"() {
        given:
        def alice = newAccount(USD: 100)
        saved(send('first', alice, 40))

        expect:
        writers[0].cached.of([dollarsOf(alice)] as Set)*.balance() == [60.0]

        when: 'someone changes the balance by hand'
        jdbc.sql('UPDATE balances SET starting_balance = 200, balance = 160 WHERE account_id = ?').param(alice).update()
        saved(send('second', alice, 100))

        then:
        thrown(LedgerChangedException)
        writers[0].cached.of([dollarsOf(alice)] as Set) == []

        expect:
        saved(send('second', alice, 100)) == [RECORDED]
        balance(alice) == 60
    }

    def "a payment that does not fit in a balance that is cached wrongly is recorded with the right one"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 9999999999999900)]
        saved(pay('first', alice, bob, 1))
        jdbc.sql("UPDATE balances SET starting_balance = 99, balance = 100 WHERE account_id = '$bob'").update()

        expect:
        again(writers[0], [pay('second', alice, bob, 99)]) == [RECORDED]
        balance(bob) == 199
    }

    def "a balance that is cached wrongly refuses nobody"() {
        given:
        def alice = newAccount(USD: 10)
        saved(send('first', alice, 1))
        jdbc.sql('UPDATE balances SET starting_balance = 500, balance = 499 WHERE account_id = ?').param(alice).update()

        when:
        saved(send('second', alice, 100))

        then:
        thrown(LedgerChangedException)
        saved(send('second', alice, 100)) == [RECORDED]
    }

    def "a balance that would not fit in the table is a wrong request, and the rest is saved"() {
        given:
        def (alice, bob) = [newAccount(USD: 100), newAccount(USD: 9999999999999999.0)]

        when:
        def answers = saved(pay('large', alice, bob, 1), send('fine', alice, 40))

        then:
        answers[0].cause() instanceof InvalidLedgerRequestException
        answers[1] == RECORDED
        balance(alice) == 60
    }

    def "a group cannot be saved inside a transaction that could still be undone"() {
        given:
        def alice = newAccount(USD: 100)

        when:
        new Database(new DataSourceTransactionManager(writers[0].connection)).inTransaction({ tx ->
            saved(send('inside', alice, 40))
        } as Consumer)

        then:
        thrown(OpenTransactionException)
        recorded(id('inside')) == []
    }

    def "a group sees what others commit, whatever the default of the database"() {
        given:
        def one = new SingleConnectionDataSource(PostgresServer.url('postgres', LedgerDatabase.NAME), true)
        def client = JdbcClient.create(one)
        client.sql("SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL REPEATABLE READ").update()
        def isolation = { client.sql('SHOW transaction_isolation').query(String).single() }

        expect:
        isolation() == 'repeatable read'
        new Database(new DataSourceTransactionManager(one)).inTransaction({ isolation() } as Function) == 'read committed'

        cleanup:
        one.destroy()
    }

    def "two writers at once, one with #first and one with #second: each payment goes one way"() {
        given:
        def alice = newAccount(USD: 1000)
        def names = (1..20).collect { "both_$it".toString() }
        saved(*names.collect { send(it, alice, 10) })
        if (first == 'giveBackAfterDeliver') {
            saved(*names.collect { deliver(it, 10) })
        }

        when: 'the second has them in the other order'
        def groups = [names.collect { "$first"(it) }, names.reverse().collect { "$second"(it) }]
        def both = [writers[0], writers[1]]
        atOnce(2) { index -> again(both[index], groups[index]) }

        then:
        names.every { recorded(id(it)).size() == transactions }

        where:
        first                  | second                 || transactions
        'deliver'              | 'giveBack'             || 2
        'deliver'              | 'deliver'              || 2
        'giveBackAfterDeliver' | 'giveBackAfterDeliver' || 3
    }

    def "two writers at once, one that sends dollars and one that pays euros: each payment takes money once"() {
        given:
        def (alice, bob) = [newAccount(USD: 10000, EUR: 10000), newAccount(EUR: 0)]
        def both = [writers[0], writers[1]]
        def euros = { String name ->
            new LedgerRequest.Pay(id(name), new SentMoney(alice, new Amount(1.0, Currency.EUR), 0.0), bob, new Amount(1.0, Currency.EUR))
        }

        when:
        def names = (1..40).collect { round -> (1..10).collect { "euros_${round}_$it" } }
        names.each { group -> atOnce(2) { index -> again(both[index], group.collect { index ? euros(it) : send(it, alice, 1) }) } }

        then:
        names.flatten().every { recorded(id("$it")).size() == 1 }
        balance(alice) + balance(alice, 'EUR') == 19600
    }

    def "an error of the database does not say who was paid"() {
        when:
        JdbcClient.create(writers[0].connection)
                .sql("INSERT INTO accounts (id, kind, name, bank, account_number) VALUES ('wrong', 'OUTSIDE', 'Mallory', NULL, '12345')").update()

        then:
        def refused = thrown(DataIntegrityViolationException)
        !refused.mostSpecificCause.message.contains('Mallory')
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
        answers.every { it == RECORDED || it instanceof LedgerResult.Refused }
        balance(alice) + balance(bob) == 200
    }

    def "a save on a connection without the lock is refused, while another connection has it"() {
        given: 'as behind a pooler, which gave this writer another connection'
        def alice = newAccount(USD: 100)
        def writer = new TestWriter(100)
        JdbcClient.create(writer.connection).sql('SELECT pg_advisory_unlock(100)').query(Boolean).single()
        def other = dataSource.connection
        other.createStatement().execute('SELECT pg_advisory_lock(100)')

        when:
        writer.save([send('refused', alice, 40)])

        then:
        thrown(WriterLockLostException)
        recorded(id('refused')) == []

        when: 'it stays lost, also when the other one is gone'
        other.close()

        then:
        !writer.lock.isHeld()

        cleanup:
        other.close()
        writer.close()
    }

    def "a commit with the warning #code is not an answer, and the writer stays the writer"() {
        given: 'a trigger that gives the warning when the commit has begun'
        def table = "warned_${UUID.randomUUID().toString().replace('-', '')}".toString()
        jdbc.sql("CREATE TABLE $table (id INT)".toString()).update()
        jdbc.sql("GRANT INSERT ON $table TO $LedgerDatabase.APP".toString()).update()
        jdbc.sql("""CREATE FUNCTION ${table}_warn() RETURNS trigger LANGUAGE plpgsql AS
                    'BEGIN RAISE WARNING USING ERRCODE = ''$code'', MESSAGE = ''from the commit''; RETURN NULL; END'""".toString()).update()
        jdbc.sql("""CREATE CONSTRAINT TRIGGER warn AFTER INSERT ON $table DEFERRABLE INITIALLY DEFERRED
                    FOR EACH ROW EXECUTE FUNCTION ${table}_warn()""".toString()).update()
        def writer = new TestWriter(5)

        when:
        writer.lock.commit { JdbcClient.create(writer.connection).sql("INSERT INTO $table VALUES (1)".toString()).update() }

        then:
        def notConfirmed = thrown(CommitNotConfirmedException)
        notConfirmed.message.contains(code)
        notConfirmed.cause.message == 'from the commit'
        writer.lock.held

        cleanup:
        writer?.close()
        jdbc.sql("DROP TABLE IF EXISTS $table".toString()).update()
        jdbc.sql("DROP FUNCTION IF EXISTS ${table}_warn()".toString()).update()

        where:
        code << ['01000', '57P01', '25P01', '01234', 'XX001']
    }

    def "a warning from before the commit does not count"() {
        given:
        def alice = newAccount(USD: 100)
        (writers[0].connection.connection as ConnectionProxy).targetConnection.addWarning(new SQLWarning('an old one'))

        expect:
        saved(send('warned', alice, 40)) == [RECORDED]
    }

    private static AccountBalanceId dollarsOf(String account) {
        new AccountBalanceId(account, Currency.USD)
    }

    private ClientId id(String name) {
        new ClientId(Product.TRANSFER, "${transfer}_$name")
    }

    private LedgerRequest send(String name, String sender, Object amount) {
        new LedgerRequest.Send(id(name), dollars(sender, amount), new Receiver.Outside(BOB, Bank.PARTNER), Currency.USD)
    }

    private LedgerRequest pay(String name, String sender, String receiver, Object amount) {
        new LedgerRequest.Pay(id(name), dollars(sender, amount), receiver, new Amount(amount as BigDecimal, Currency.USD))
    }

    private LedgerRequest deliver(String name, Object amount = 10) {
        new LedgerRequest.Deliver(id(name), new Amount(amount as BigDecimal, Currency.USD), Optional.of(Bank.PARTNER))
    }

    private LedgerRequest giveBack(String name, boolean afterDeliver = false) {
        new LedgerRequest.Return(id(name), afterDeliver)
    }

    private LedgerRequest giveBackAfterDeliver(String name) {
        giveBack(name, true)
    }

    private static SentMoney dollars(String sender, Object amount) {
        new SentMoney(sender, new Amount(amount as BigDecimal, Currency.USD), 0.0)
    }

    private List<List> recorded(ClientId id) {
        recorded(id.id())
    }

    private int refusals(ClientId id) {
        refusals(id.id())
    }

    private List<LedgerResult> saved(LedgerRequest... requests) {
        writers[0].save(requests.toList())
    }

    private List<LedgerResult> again(TestWriter writer, List<LedgerRequest> requests) {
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
}
