package com.example.ledger

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.springframework.jdbc.core.simple.JdbcClient
import spock.lang.Shared
import spock.lang.Specification

import java.sql.SQLException
import java.time.Duration
import java.util.concurrent.TimeUnit

// What each user of the database can do, after the app has run as it does in production. It has a PostgreSQL of its own,
// because users belong to the whole server, and the app runs as a process of its own, because it has to end by itself.
class PermissionsSpec extends Specification {

    static final String NOT_ALLOWED = '42501'

    @Shared
    EmbeddedPostgres postgres = EmbeddedPostgres.builder().setPGStartupWait(Duration.ofSeconds(60)).start()

    @Shared
    JdbcClient admin = JdbcClient.create(postgres.postgresDatabase)

    def setupSpec() {
        createUsers()
        migrate()
        admin.sql("INSERT INTO accounts (id, kind) VALUES ('acc_1', 'CUSTOMER')").update()
        admin.sql("INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('acc_1', 'USD', 100, 100)").update()
    }

    def cleanupSpec() {
        postgres.close()
    }

    def "the setup and the migrations can run again, and change nothing"() {
        given:
        def before = migrations()

        when:
        createUsers()
        migrate()

        then:
        before == ['1', '2']
        migrations() == before
    }

    def "the user of the migrations owns every table, and is not an administrator"() {
        expect:
        admin.sql("SELECT DISTINCT tableowner FROM pg_tables WHERE schemaname = 'public'").query(String).list() == ['ledger_migrations']
        admin.sql("SELECT count(*) FROM pg_roles WHERE rolname LIKE 'ledger%' AND (rolsuper OR rolcreaterole OR rolcreatedb)").query(Integer).single() == 0
    }

    def "the ledger service can lock a balance and change its amount"() {
        when:
        run('ledger_service', "SELECT * FROM balances WHERE account_id = 'acc_1' FOR UPDATE")
        run('ledger_service', "UPDATE balances SET balance = 60 WHERE account_id = 'acc_1'")

        then:
        admin.sql("SELECT balance FROM balances WHERE account_id = 'acc_1'").query(BigDecimal).single() == 60
    }

    def "the ledger service cannot #statement"() {
        when:
        run('ledger_service', statement)

        then:
        def refused = thrown(SQLException)
        refused.SQLState == NOT_ALLOWED

        where:
        statement << [
                'UPDATE balances SET starting_balance = 1',
                "UPDATE balances SET account_id = 'acc_2'",
                "INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES ('acc_1', 'EUR', 1, 1)",
                'DELETE FROM balances',
                'TRUNCATE balances',
                'ALTER TABLE balances DROP COLUMN balance',
                'ALTER TABLE balances DISABLE TRIGGER USER',
                'DROP TABLE balances',
                'CREATE TABLE another (id INT)',
                'CREATE TEMPORARY TABLE another (id INT)',
                "UPDATE accounts SET name = 'Bob'",
                'DELETE FROM accounts',
                'UPDATE ledger_transactions SET amount = 1',
                'DELETE FROM ledger_transactions',
                'UPDATE ledger_entries SET amount = 1',
                'DELETE FROM ledger_entries',
                'UPDATE refused_payments SET reason = reason',
                'DELETE FROM refused_payments',
                'SELECT * FROM flyway_schema_history',
        ]
    }

    def "another user cannot connect"() {
        given:
        admin.sql('CREATE ROLE someone LOGIN').update()

        when:
        run('someone', 'SELECT 1')

        then:
        def refused = thrown(SQLException)
        refused.SQLState == NOT_ALLOWED
    }

    def "another user who may connect and read cannot change a balance"() {
        given:
        admin.sql('CREATE ROLE a_reader LOGIN').update()
        admin.sql('GRANT CONNECT ON DATABASE postgres TO a_reader').update()
        admin.sql('GRANT USAGE ON SCHEMA public TO a_reader').update()
        admin.sql('GRANT SELECT ON balances TO a_reader').update()
        run('a_reader', 'SELECT * FROM balances')

        when:
        run('a_reader', 'UPDATE balances SET balance = 1')

        then:
        def refused = thrown(SQLException)
        refused.SQLState == NOT_ALLOWED
    }

    private void createUsers() {
        run('postgres', new File('ledger-migrations/setup.sql').text)
    }

    /** A process of its own, which has to end by itself. */
    private void migrate() {
        def app = new ProcessBuilder("${System.getProperty('java.home')}/bin/java", '-cp', System.getProperty('java.class.path'),
                LedgerMigrationsApplication.name, "--spring.datasource.url=${postgres.getJdbcUrl('ledger_migrations', 'postgres')}")
                .inheritIO().start()
        try {
            assert app.waitFor(60, TimeUnit.SECONDS)
            assert app.exitValue() == 0
        } finally {
            app.destroyForcibly()
        }
    }

    private List<String> migrations() {
        admin.sql('SELECT version FROM flyway_schema_history ORDER BY installed_rank').query(String).list()
    }

    private void run(String user, String sql) {
        postgres.getDatabase(user, 'postgres').connection.withCloseable { it.createStatement().execute(sql) }
    }
}
