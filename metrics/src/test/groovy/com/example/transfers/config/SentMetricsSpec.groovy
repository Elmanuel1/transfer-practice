package com.example.transfers.config

import com.sun.net.httpserver.HttpServer
import io.micrometer.core.instrument.MeterRegistry
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest
import io.opentelemetry.proto.metrics.v1.Metric
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Import
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue

import static java.util.concurrent.TimeUnit.SECONDS

// Reads what an app with the settings of this module sends to a collector.
class SentMetricsSpec extends Specification {

    static final LIMITS_IN_SECONDS = [0.005, 0.01, 0.025, 0.05, 0.1, 0.2, 0.5, 1, 2, 5, 10, 60, 300]

    def received = new LinkedBlockingQueue<byte[]>()

    def collector = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)

    def setup() {
        collector.createContext('/') { call ->
            received << call.requestBody.bytes
            call.sendResponseHeaders(200, -1)
            call.close()
        }
        collector.start()
    }

    def cleanup() {
        collector.stop(0)
    }

    def "a time is sent in seconds"() {
        when:
        def sent = sentBy { app -> app.getBean(Metrics).age('things.age', 'Age', { Instant.now().minusSeconds(600) }) }

        then:
        def age = metric(sent, 'things.age')
        age.unit == 'seconds'
        age.gauge.getDataPoints(0).asDouble >= 600
        age.gauge.getDataPoints(0).asDouble < 660
    }

    def "a call over gRPC is sent with the limits of the histogram"() {
        when:
        def sent = sentBy { app -> app.getBean(MeterRegistry).timer(name).record(Duration.ofMillis(150)) }

        then:
        def point = metric(sent, name).histogram.getDataPoints(0)
        point.explicitBoundsList*.toBigDecimal() == LIMITS_IN_SECONDS*.toBigDecimal()
        point.bucketCountsList.indexOf(1L) == LIMITS_IN_SECONDS.indexOf(0.2)

        where:
        name << ['grpc.server', 'grpc.client']
    }

    def "two instances of an app have the same name and two ids"() {
        when:
        def (one, other) = [sentBy {}, sentBy {}]

        then:
        attribute(one, 'service.name') == 'some-app'
        attribute(other, 'service.name') == 'some-app'
        attribute(one, 'service.instance.id') ==~ /[0-9a-f-]{36}/
        attribute(one, 'service.instance.id') != attribute(other, 'service.instance.id')
    }

    def "a collector that never answers does not keep an app from stopping"() {
        given:
        def end = new CountDownLatch(1)
        collector.createContext('/silent') { end.await() }
        def app = start('/silent')

        when:
        def before = System.nanoTime()
        app.close()

        then:
        Duration.ofNanos(System.nanoTime() - before) < Duration.ofSeconds(8)

        cleanup:
        end.countDown()
    }

    /** An app sends its metrics a last time when it stops. */
    private ExportMetricsServiceRequest sentBy(Closure work) {
        def app = start('/v1/metrics')
        work(app)
        app.close()
        ExportMetricsServiceRequest.parseFrom(received.poll(10, SECONDS))
    }

    private ConfigurableApplicationContext start(String path) {
        new SpringApplicationBuilder(SomeApp).web(WebApplicationType.NONE).run(
                '--spring.application.name=some-app',
                '--spring.config.import=classpath:metrics.properties',
                "--management.otlp.metrics.export.url=http://127.0.0.1:$collector.address.port$path")
    }

    private static Metric metric(ExportMetricsServiceRequest sent, String name) {
        sent.getResourceMetrics(0).scopeMetricsList*.metricsList.flatten().find { it.name == name }
    }

    private static String attribute(ExportMetricsServiceRequest sent, String key) {
        sent.getResourceMetrics(0).resource.attributesList.find { it.key == key }.value.stringValue
    }

    @EnableAutoConfiguration
    @Import(Metrics)
    static class SomeApp {}
}
