package com.example.ledger

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** An app that runs in a process of its own until the tests end. */
class AppProcess {

    // The shell gets the end of its input when the tests end, also when they are killed. It then stops the app.
    private static final String STOP_WITH_THE_TESTS = '"$@" & exec > /dev/null 2>&1; cat; kill $!'
    private static final long LONGEST_START = TimeUnit.SECONDS.toNanos(60)

    private final String name
    private final Process process
    private final List<String> log = new CopyOnWriteArrayList<>()
    private volatile boolean ended

    /** The name of the system property with the path of its jar. */
    AppProcess(String jar, String databaseUrl) {
        name = jar
        process = new ProcessBuilder('sh', '-c', STOP_WITH_THE_TESTS, 'sh',
                "${System.getProperty('java.home')}/bin/java".toString(), '-Xmx256m', '-jar', System.getProperty(jar),
                "--spring.datasource.url=$databaseUrl".toString(),
                '--spring.grpc.server.port=0',
                '--management.otlp.metrics.export.enabled=false')
                .redirectErrorStream(true).start()
        Thread.startVirtualThread { readLog() }
    }

    int port() {
        (waitFor('gRPC Server started') =~ /port: (\d+)/)[0][1] as int
    }

    /** Returns the first line of its log with these words. */
    String waitFor(String words) {
        def start = System.nanoTime()
        while (System.nanoTime() - start < LONGEST_START) {
            // Asked before the search, so the last lines are there too.
            def last = ended
            def line = log.find { it.contains(words) }
            if (line != null) {
                return line
            }
            if (last) {
                break
            }
            sleep(20)
        }
        throw new IllegalStateException("$name${ended ? ' stopped, and' : ''} did not say '$words'. Its log:\n${log.join('\n')}")
    }

    // The log ends when the app does. Each line is also printed, so the report of the tests has it.
    private void readLog() {
        try {
            process.inputStream.eachLine {
                log << it
                println("[$name] $it")
            }
        } finally {
            ended = true
        }
    }
}
