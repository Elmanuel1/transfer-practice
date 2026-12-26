package com.example.ledger.config;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes the log to the console on a thread of its own, so a console that hangs stops nothing else. */
@Component
@RequiredArgsConstructor
class AsyncConsole {

    private final WriterSizes sizes;

    @PostConstruct
    void start() {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Appender<ILoggingEvent> console = root.getAppender("CONSOLE");
        // Another app in the same process, as in the tests, has done it.
        if (console == null) {
            return;
        }
        AsyncAppender async = new AsyncAppender();
        async.setContext(root.getLoggerContext());
        async.setName("ASYNC_CONSOLE");
        // One line for each request that can wait. When these are full, more lines are dropped.
        async.setQueueSize(sizes.queueSize());
        async.setDiscardingThreshold(0);
        async.setNeverBlock(true);
        async.addAppender(console);
        async.start();
        root.addAppender(async);
        root.detachAppender(console);
    }
}
