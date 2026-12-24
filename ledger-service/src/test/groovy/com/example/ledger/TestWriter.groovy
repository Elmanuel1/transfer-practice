package com.example.ledger

import com.example.ledger.database.WriterConnection
import com.example.ledger.database.WriterLock
import com.example.ledger.models.ledger.LedgerAnswer
import com.example.ledger.models.ledger.LedgerRequest
import com.example.ledger.services.ledger.LedgerService
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient

/** A writer without a queue, next to the one of the app. Its lock has another number, so both can save at once. */
class TestWriter implements AutoCloseable {

    final long number
    final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()
    final WriterConnection connection
    final WriterLock lock

    TestWriter(long number, String url = LedgerSpecification.POSTGRES.getJdbcUrl('postgres', 'postgres')) {
        this.number = number
        def settings = new DataSourceProperties(url: url)
        connection = new WriterConnection(settings, number)
        lock = connection.waitForLock()
        context.registerBean(JdbcClient, { JdbcClient.create(connection) })
        context.registerBean(JdbcTemplate, { new JdbcTemplate(connection) })
        context.scan('com.example.ledger.services', 'com.example.ledger.repositories')
        context.refresh()
    }

    List<LedgerAnswer> save(List<LedgerRequest> requests) {
        context.getBean(LedgerService).recordAll(lock, requests)
    }

    @Override
    void close() {
        lock.close()
        context.close()
    }
}
