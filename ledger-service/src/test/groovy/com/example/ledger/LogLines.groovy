package com.example.ledger

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import org.slf4j.LoggerFactory

import java.util.concurrent.CopyOnWriteArrayList

/** What the ledger writes to its log while a test runs. */
class LogLines extends AppenderBase<ILoggingEvent> implements AutoCloseable {

    private static final Logger LEDGER = LoggerFactory.getLogger('com.example.ledger') as Logger

    final List<ILoggingEvent> all = new CopyOnWriteArrayList<>()
    private final Closure<?> onLine

    LogLines(Closure<?> onLine = {}) {
        this.onLine = onLine
        context = LEDGER.loggerContext
        start()
        LEDGER.addAppender(this)
    }

    @Override
    protected void append(ILoggingEvent line) {
        onLine(line)
        all << line
    }

    List<ILoggingEvent> of(Level level) {
        all.findAll { it.level == level }
    }

    /** The lines about one payment. */
    List<ILoggingEvent> about(String transferId) {
        all.findAll { line -> line.keyValuePairs.any { it.key == 'transfer_id' && it.value == transferId } }
    }

    @Override
    void close() {
        LEDGER.detachAppender(this)
    }
}
