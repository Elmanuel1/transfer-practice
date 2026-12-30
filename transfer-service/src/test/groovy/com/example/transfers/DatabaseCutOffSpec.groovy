package com.example.transfers

import com.example.ledger.SilentNetwork
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.database.PostgresServer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.TransactionException
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

import static java.util.concurrent.TimeUnit.SECONDS
import static org.junit.jupiter.api.Assertions.assertThrows

// The network between the app and PostgreSQL is cut: nothing arrives, and nobody gets an error.
@DirtiesContext
class DatabaseCutOffSpec extends ApiSpecification {

    @Shared
    @AutoCleanup
    static SilentNetwork network = new SilentNetwork(PostgresServer.port)

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry settings) {
        PostgresDatabase.useAs('cut_off', settings, ['ALL ON ALL TABLES IN SCHEMA public'])
        settings.add('spring.datasource.url') { PostgresServer.url('cut_off', 'postgres', network.server.localPort) }
    }

    @Autowired
    Database database

    @Autowired
    JdbcClient app

    @Override
    JdbcClient testDataJdbc() {
        PostgresDatabase.OWNER
    }

    def "PostgreSQL has the limit of #setting"() {
        expect:
        app.sql("SHOW $setting").query(String).single() == limit

        where:
        setting                               | limit
        'lock_timeout'                        | '2s'
        'statement_timeout'                   | '4s'
        'idle_in_transaction_session_timeout' | '5s'
    }

    def "a customer gets an answer, a locked row is free again, and the app works when the network is back"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0)
        def locked = createTransfer(quote(from, to, 100).body.id).body.id
        def seen = [:]

        when:
        database.inTransaction({ tx ->
            app.sql('SELECT id FROM transfers WHERE id = ? FOR NO KEY UPDATE').param(locked).query(String).single()
            network.silent = true
            // Without a limit, the statement below ends only then, and the test fails instead of waiting forever.
            CompletableFuture.delayedExecutor(9, SECONDS).execute { network.silent = false }
            try {
                def answer = CompletableFuture.supplyAsync { get("/accounts/$from").status }
                assertThrows(DataAccessException) { app.sql('SELECT 1').query(Integer).single() }
                seen.failedDuringTheCut = network.silent
                seen.status = answer.get(3, SECONDS)
                new PollingConditions(timeout: 2).eventually {
                    assert jdbc.sql('SELECT id FROM transfers WHERE id = ? FOR NO KEY UPDATE NOWAIT').param(locked).query(String).single() == locked
                }
                seen.rowIsFree = network.silent
            } finally {
                network.silent = false
            }
        } as Consumer<DbTransaction>)

        then: "PostgreSQL has ended the transaction, and that error hides any other from above"
        thrown(TransactionException)
        seen == [failedDuringTheCut: true, status: 500, rowIsFree: true]

        and:
        createTransfer(quote(from, to, 100).body.id).status == 201
        balances(from) == [798, 798]
    }
}
