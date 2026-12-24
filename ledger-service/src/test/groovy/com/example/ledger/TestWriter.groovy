package com.example.ledger

import com.example.ledger.config.WriterTimeLimits
import com.example.ledger.database.WriterConnection
import com.example.ledger.database.WriterLock
import com.example.ledger.models.accountbalance.RememberedBalances
import com.example.ledger.models.ledger.LedgerAnswer
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.services.ledger.LedgerService
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient

import java.time.Duration

/** A writer without a queue, next to the one of the app. Its lock has another number, so both can save at once. */
class TestWriter implements AutoCloseable {

    static final WriterTimeLimits LIMITS = new WriterTimeLimits(Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(10))

    final long number
    final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()
    final WriterConnection connection
    final WriterLock lock
    final RememberedBalances remembered = new RememberedBalances(100_000)

    TestWriter(long number, String url = LedgerSpecification.POSTGRES.getJdbcUrl('postgres', 'postgres')) {
        this.number = number
        def settings = new DataSourceProperties(url: url)
        connection = new WriterConnection(settings, LIMITS, number)
        lock = connection.waitForLock()
        context.registerBean(JdbcClient, { JdbcClient.create(connection) })
        context.scan('com.example.ledger.services', 'com.example.ledger.repositories')
        context.refresh()
    }

    List<LedgerAnswer> save(List<LedgerRequest> requests) {
        context.getBean(LedgerService).recordAll(lock, remembered, requests)
    }

    @Override
    void close() {
        lock.close()
        context.close()
    }
}
