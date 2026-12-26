package com.example.transfers.config

import com.example.transfers.clients.KafkaServer
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.serialization.StringSerializer
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.kafka.config.KafkaListenerEndpointRegistry
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

// With a real Kafka, so it runs in CI: ./gradlew :retries:kafkaTest
class RetriesKafkaSpec extends Specification {

    static final String TOPIC = 'requests'
    static final List<Duration> DELAYS = [Duration.ofSeconds(1), Duration.ofSeconds(3)]
    // When each transfer was tried, and how many of its first tries get no answer.
    static final Map<String, List<Instant>> TRIES = new ConcurrentHashMap<>()
    static final Map<String, Integer> FAILURES = new ConcurrentHashMap<>()

    @Shared
    @AutoCleanup
    KafkaProducer<String, String> producer = new KafkaProducer<>(
            ['bootstrap.servers': KafkaServer.address, 'enable.idempotence': false], new StringSerializer(), new StringSerializer())

    @Shared
    @AutoCleanup
    Admin admin = Admin.create('bootstrap.servers': KafkaServer.address)

    @Shared
    @AutoCleanup
    ConfigurableApplicationContext app

    def soon = new PollingConditions(timeout: 20)

    def setupSpec() {
        app = start(AppWithHandler)
    }

    def "every topic is made with the partitions of the settings"() {
        expect:
        def made = admin.describeTopics([TOPIC, "$TOPIC-retry-0".toString(), "$TOPIC-retry-1".toString()]).allTopicNames().get()
        made.values()*.partitions()*.size() == [2, 2, 2]
        !admin.listTopics().names().get().any { it.contains('dlt') }
    }

    def "a request without an answer is tried again after each delay, and never a fourth time"() {
        given:
        def id = send(failures: 9)

        when:
        soon.eventually { assert exhausted('DELIVER') == 1 }
        sleep(5000)

        then:
        TRIES[id].size() == 3
        Duration.between(TRIES[id][0], TRIES[id][1]) >= DELAYS[0]
        Duration.between(TRIES[id][1], TRIES[id][2]) >= DELAYS[1]
        exhausted('DELIVER') == 1
    }

    def "a request that gets its answer at try #tries is not tried again, and other requests do not wait for it"() {
        given:
        def id = send(failures: tries - 1)
        def other = send(failures: 0)

        when:
        soon.eventually { assert TRIES[id]?.size() == tries && TRIES[other]?.size() == 1 }
        sleep(4000)

        then:
        TRIES[id].size() == tries
        tries == 1 || TRIES[other][0] < TRIES[id].last()

        where:
        tries << [1, 2, 3]
    }

    def "a message that arrives twice is given to the app twice, which looks whether the request is done"() {
        given:
        def id = send(failures: 0)

        when:
        producer.send(new ProducerRecord<>(TOPIC, id, message(id, '"DELIVER"')))

        then:
        soon.eventually { assert TRIES[id]?.size() == 2 }
    }

    def "a message that has no request, is empty or cannot be read holds up nothing"() {
        given:
        def none = UUID.randomUUID().toString()

        when:
        [message(none, 'null'), null, 'not json'].each { producer.send(new ProducerRecord<>(TOPIC, 0, 'key', it)).get() }
        def id = UUID.randomUUID().toString()
        producer.send(new ProducerRecord<>(TOPIC, 0, 'key', message(id, '"DELIVER"')))

        then:
        soon.eventually { assert TRIES[id]?.size() == 1 }
        !TRIES[none]
    }

    def "a request that arrives while the app is down is carried out when it runs again"() {
        given:
        app.close()
        def id = send(failures: 0)

        when:
        app = start(AppWithHandler)

        then:
        soon.eventually { assert TRIES[id]?.size() == 1 }
    }

    def "an app without a handler starts and listens to nothing"() {
        when:
        def without = start(AppWithoutHandler)

        then:
        without.getBeanProvider(RequestListener).ifAvailable == null
        without.getBeanProvider(KafkaListenerEndpointRegistry).ifAvailable?.listenerContainers in [null, []]

        cleanup:
        without?.close()
    }

    private String send(Map<String, Integer> request) {
        def id = UUID.randomUUID().toString()
        FAILURES[id] = request.failures
        producer.send(new ProducerRecord<>(TOPIC, id, message(id, '"DELIVER"'))).get()
        id
    }

    // As Debezium sends it: the two columns of the row.
    private static String message(String id, String waitingFor) {
        """{"id":"$id","waiting_for":$waitingFor}"""
    }

    private double exhausted(String request) {
        app.getBean(MeterRegistry).find('transfer.requests.exhausted').tag('request', request).counter()?.count() ?: 0
    }

    private static ConfigurableApplicationContext start(Class<?> application) {
        new SpringApplicationBuilder(application).web(WebApplicationType.NONE).run(
                '--spring.application.name=retries-test',
                '--spring.config.import=classpath:retries.properties',
                "--spring.kafka.bootstrap-servers=$KafkaServer.address",
                '--retries.topics.copies=1',
                '--retries.topics.min-copies-in-sync=1',
                '--retries.topics.partitions=2')
    }

    @EnableAutoConfiguration
    @Import(Metrics)
    static class AppWithoutHandler {

        @Bean
        MeterRegistry registry() {
            new SimpleMeterRegistry()
        }
    }

    @EnableAutoConfiguration
    @Import(Metrics)
    static class AppWithHandler {

        @Bean
        MeterRegistry registry() {
            new SimpleMeterRegistry()
        }

        @Bean
        RequestHandler handler() {
            new RequestHandler() {
                String topic() { TOPIC }

                List<Duration> delays() { DELAYS }

                void handle(String id) {
                    def tries = TRIES.computeIfAbsent(id) { new CopyOnWriteArrayList<Instant>() }
                    tries << Instant.now()
                    if (tries.size() <= FAILURES.getOrDefault(id, 0)) {
                        throw new IllegalStateException('no answer')
                    }
                }
            }
        }
    }
}
