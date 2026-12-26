package com.example.transfers.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

class ConfirmJobSpec extends Specification {

    def registry = new SimpleMeterRegistry()
    def handler = Mock(ConfirmHandler) { requests() >> ['SEND', 'DELIVER'] }
    def log = new ListAppender<ILoggingEvent>()

    def setup() {
        log.start()
        logger().addAppender(log)
    }

    def cleanup() {
        logger().detachAppender(log)
    }

    def "an app with a handler gets the job, with the settings of the file"() {
        given:
        def moments = [:]
        def started = null
        handler.countOverdue(*_) >> { request, takesMoneyBefore, recordsResultBefore ->
            moments.overdue = [takesMoneyBefore, recordsResultBefore]
            0
        }
        handler.confirm(*_) >> { since, closeBefore, size -> moments.confirm = [since, closeBefore, size] }

        when:
        app().withBean(ConfirmHandler, { handler }).run {
            def job = it.getBean(Job)
            assert [job.name(), job.every(), job.withoutRedis()] == ['manual-confirm', Duration.ofMinutes(5), Job.WithoutRedis.RUN]
            started = Instant.now()
            job.run()
        }

        then: "a request that takes money counts from 21 minutes on, and one that records a result from 11"
        moments.overdue.collect { minutes(it, started) } == [21, 11]
        moments.confirm[0..1].collect { minutes(it, started) } == [5, 15]
        moments.confirm[2] == 100
        log.list.empty
    }

    def "an app without a handler gets no job"() {
        expect:
        app().run { assert it.getBeansOfType(Job).isEmpty() }
    }

    def "the number of requests that a person has to look at is in one line, before the calls, also when those fail"() {
        given:
        def job = new ConfirmJob(handler, new ConfirmProperties(
                Duration.ofMinutes(5), Duration.ofMinutes(5), 100, Duration.ofMinutes(15), Duration.ofMinutes(5), Duration.ofMinutes(6)), new Metrics(registry))
        def linesBefore = null
        handler.countOverdue('SEND', _, _) >> 2
        handler.countOverdue('DELIVER', _, _) >> 1

        when:
        job.run()

        then:
        thrown(IllegalStateException)
        1 * handler.confirm(*_) >> { linesBefore = log.list.size(); throw new IllegalStateException('the ledger is down') }
        linesBefore == 1
        log.list.collect { [it.level, it.formattedMessage] } == [[Level.ERROR, '3 requests wait for longer than their limit, a person has to look']]
        ['SEND', 'DELIVER'].collect { registry.get('transfer.requests.overdue').tag('request', it).gauge().value() } == [2, 1]
    }

    private ApplicationContextRunner app() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues('spring.config.import=classpath:metrics.properties,classpath:manual-confirm.properties')
                .withConfiguration(AutoConfigurations.of(ConfirmConfig))
                .withBean(Metrics, { new Metrics(registry) })
    }

    private static long minutes(Instant moment, Instant now) {
        Math.round(Duration.between(moment, now).toMillis() / 60000)
    }

    private static Logger logger() {
        LoggerFactory.getLogger(ConfirmJob) as Logger
    }
}
