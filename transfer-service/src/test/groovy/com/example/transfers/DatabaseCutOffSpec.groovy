package com.example.transfers

import com.example.ledger.SilentNetwork
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.database.PostgresServer
import org.springframework.beans.factory.annotation.Autowired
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

    def "a customer gets an answer, a locked row is free again, and the app works when the network is back"() {
        given:
        def from = newAccount(1000)
        def quoted = quote(from, newAccount(0), 100).body.id

        when:
        database.inTransaction({ tx ->
            app.sql('SELECT id FROM quotes WHERE id = ? FOR UPDATE').param(quoted).query(String).single()
            network.silent = true
            try {
                // At most 5 seconds for a connection and 5 for an answer.
                assert CompletableFuture.supplyAsync { get("/accounts/$from").status }.get(11, SECONDS) == 500
                new PollingConditions(timeout: 5).eventually {
                    assert jdbc.sql('SELECT id FROM quotes WHERE id = ? FOR UPDATE NOWAIT').param(quoted).query(String).single() == quoted
                }
            } finally {
                network.silent = false
            }
        } as Consumer<DbTransaction>)

        then: "PostgreSQL has ended the transaction"
        thrown(TransactionException)

        and:
        createTransfer(quoted).status == 201
        balances(from) == [899, 899]
    }
}
