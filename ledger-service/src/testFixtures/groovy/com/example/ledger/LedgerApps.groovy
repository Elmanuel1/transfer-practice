package com.example.ledger

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry

/**
 * Both apps of the ledger, started once for all the tests of a module. Each runs in a process of its own, as when it is
 * deployed, because all apps have an application.properties. The build file of the module needs gradle/ledger-apps.gradle.
 */
class LedgerApps {

    /** As the owner of the tables. */
    static final JdbcClient JDBC = JdbcClient.create(LedgerDatabase.dataSource())
    private static final AppProcess SERVICE = new AppProcess('ledger.service.jar', LedgerDatabase.url())
    private static final AppProcess READER = new AppProcess('ledger.reader.jar', LedgerDatabase.readerUrl())

    static {
        // The same customers and money as in the test data of core.
        openAccount('acc_1', [USD: 1000, EUR: 200])
        openAccount('acc_2', [USD: 50])
        openAccount('acc_3', [CAD: 500])
        openAccount('acc_4', [EUR: 200])
        SERVICE.waitFor('This instance is the writer')
    }

    /** The settings with which an app finds both. */
    static Map<String, String> addresses() {
        ['ledger.client.writer-target': "static://127.0.0.1:${SERVICE.port()}".toString(),
         'ledger.client.reader-target': "static://127.0.0.1:${READER.port()}".toString()]
    }

    /** Lets the app of a test call both. A slow machine gets more time than a customer would. */
    static void useIn(DynamicPropertyRegistry settings) {
        addresses().each { name, address -> settings.add(name) { address } }
        ['ledger-writer', 'ledger-reader'].each { settings.add("spring.grpc.client.channel.${it}.default.deadline".toString()) { '10s' } }
    }

    /** One balance for each currency. */
    static void openAccount(String id, Map<String, BigDecimal> money) {
        JDBC.sql("INSERT INTO accounts (id, kind) VALUES (?, 'CUSTOMER')").param(id).update()
        money.each { currency, amount -> addBalance(id, currency, amount) }
    }

    static void addBalance(String accountId, String currency, BigDecimal amount) {
        JDBC.sql('INSERT INTO balances (account_id, currency, starting_balance, balance) VALUES (?, ?, ?, ?)')
                .params(accountId, currency, amount, amount).update()
    }

    static void booksAreRight() {
        LedgerDatabase.booksAreRight(JDBC)
    }
}
