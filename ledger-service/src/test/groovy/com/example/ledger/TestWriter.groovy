package com.example.ledger

import com.example.ledger.config.WriterProperties
import com.example.ledger.config.WriterTimeoutProperties
import com.example.ledger.database.WriterConnection
import com.example.ledger.database.WriterLock
import com.example.ledger.models.accountbalance.BalanceCache
import com.example.ledger.models.ledger.LedgerAnswer
import com.example.ledger.models.ledger.LedgerQuestion
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.services.accountbalance.AccountBalanceService
import com.example.ledger.services.ledger.LedgerService
import com.example.transfers.database.StandbyWait
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient

import java.time.Duration

/** A writer without a queue, next to the one of the app. Its lock has another number, so both can save at once. */
class TestWriter implements AutoCloseable {

    static final WriterTimeoutProperties TIMEOUTS = new WriterTimeoutProperties(
            Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(10))

    final long number
    final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()
    final WriterConnection connection
    final WriterLock lock

    TestWriter(long number, String url = LedgerDatabase.url()) {
        this.number = number
        def settings = new DataSourceProperties(url: url)
        connection = new WriterConnection(settings, TIMEOUTS, number)
        lock = connection.waitForLock()
        context.registerBean(JdbcClient, { JdbcClient.create(connection) })
        context.registerBean(StandbyWait)
        context.registerBean(WriterProperties, { new WriterProperties(500, 10_000, 100_000) })
        context.scan('com.example.ledger.services', 'com.example.ledger.repositories')
        context.refresh()
    }

    List<LedgerAnswer> save(List<LedgerRequest> requests) {
        context.getBean(LedgerService).answerAll(lock, requests.collect { new LedgerQuestion.ToRecord(it) })
    }

    BalanceCache getCached() {
        context.getBean(AccountBalanceService).@cached
    }

    @Override
    void close() {
        lock.close()
        context.close()
    }
}
