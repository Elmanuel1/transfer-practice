package com.example.transfers.config

import com.example.transfers.clients.KafkaServer
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.AlterConfigOp
import org.apache.kafka.clients.admin.ConfigEntry
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.config.ConfigResource
import org.apache.kafka.common.serialization.StringDeserializer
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
    static final String OTHER_TOPIC = 'results'
    static final List<Duration> OTHER_DELAYS = [Duration.ofSeconds(2)]
    // When each transfer was tried, and how many of its first tries get no answer.
    static final Map<String, List<Instant>> TRIES = new ConcurrentHashMap<>()
    static final Map<String, Integer> FAILURES = new ConcurrentHashMap<>()
    static final Map<String, Throwable> FAILS_WITH = new ConcurrentHashMap<>()

    @Shared
    @AutoCleanup
    KafkaProducer<String, String> producer = new KafkaProducer<>(
            ['bootstrap.servers': KafkaServer.address], new StringSerializer(), new StringSerializer())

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
        def made = admin.describeTopics([TOPIC, "$TOPIC-retry-0", "$TOPIC-retry-1", OTHER_TOPIC, "$OTHER_TOPIC-retry-0"]*.toString()).allTopicNames().get()
        made.values()*.partitions()*.size() == [2] * 5
        !admin.listTopics().names().get().contains("$OTHER_TOPIC-retry-1".toString())
        !admin.listTopics().names().get().any { it.contains('dlt') }
    }

    def "after #failure.class.simpleName, a request is tried again after each delay, and never a fourth time"() {
        given:
        def before = exhausted('DELIVER')
        def id = send(failures: 9, with: failure)

        when:
        soon.eventually { assert exhausted('DELIVER') == before + 1 }
        sleep(5000)

        then:
        TRIES[id].size() == 3
        Duration.between(TRIES[id][0], TRIES[id][1]) >= DELAYS[0]
        Duration.between(TRIES[id][1], TRIES[id][2]) >= DELAYS[1]
        exhausted('DELIVER') == before + 1

        where:
        failure << [new IllegalStateException('balance 12.50'), new ClassCastException('balance 12.50'), new StackOverflowError('balance 12.50')]
    }

    def "a message that waits for its next try does not have the text of the failure"() {
        given:
        def id = send(failures: 1, with: new IllegalStateException('balance 12.50'))
        def consumer = new KafkaConsumer<String, String>(
                ['bootstrap.servers': KafkaServer.address, 'auto.offset.reset': 'earliest'], new StringDeserializer(), new StringDeserializer())
        def retryTopic = "$TOPIC-retry-0".toString()
        consumer.assign([new TopicPartition(retryTopic, 0), new TopicPartition(retryTopic, 1)])
        def headers = []

        when:
        soon.eventually {
            consumer.poll(Duration.ofMillis(200)).findAll { it.key() == id }.each { headers.addAll(it.headers()) }
            assert headers
        }

        then:
        headers.every { !new String(it.value()).contains('12.50') }

        cleanup:
        consumer?.close()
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

    def "a second handler reads its own topic, with its own delays"() {
        given:
        def before = exhausted('PAID')
        def id = UUID.randomUUID().toString()
        FAILURES[id] = 9
        FAILS_WITH[id] = new IllegalStateException('no answer')

        when:
        producer.send(new ProducerRecord<>(OTHER_TOPIC, id, """{"id":"$id","status":"PAID"}""".toString())).get()
        soon.eventually { assert exhausted('PAID') == before + 1 }

        then:
        TRIES[id].size() == 2
        Duration.between(TRIES[id][0], TRIES[id][1]) >= OTHER_DELAYS[0]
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

    def "a request that waits for its next try while the app restarts is tried again"() {
        given:
        def id = send(failures: 1)
        soon.eventually { assert TRIES[id]?.size() == 1 }

        when:
        app.close()
        app = start(AppWithHandler)

        then:
        soon.eventually { assert TRIES[id].size() == 2 }
    }

    def "a request that cannot be sent to the topic of its next try stays in its own"() {
        given:
        limitRetryTopic(AlterConfigOp.OpType.SET)

        when: 'it needs more tries than it has with the topics'
        def id = send(failures: 4)

        then:
        soon.eventually { assert TRIES[id]?.size() == 5 }

        cleanup:
        limitRetryTopic(AlterConfigOp.OpType.DELETE)
    }

    def "an app without a handler starts and listens to nothing"() {
        when:
        def without = start(AppWithoutHandler)

        then:
        without.getBeanProvider(RequestListener).ifAvailable == null
        without.getBean(KafkaListenerEndpointRegistry).listenerContainers.empty

        cleanup:
        without?.close()
    }

    // All to one partition, so a request that blocks the others would show.
    private String send(Map<String, Object> request) {
        def id = UUID.randomUUID().toString()
        FAILURES[id] = request.failures as int
        FAILS_WITH[id] = request.with as Throwable ?: new IllegalStateException('no answer')
        producer.send(new ProducerRecord<>(TOPIC, 0, id, message(id, '"DELIVER"'))).get()
        id
    }

    // As Debezium sends it: the two columns of the row.
    private static String message(String id, String waitingFor) {
        """{"id":"$id","waiting_for":$waitingFor}"""
    }

    // No message fits in 1 byte, so the topic refuses each one.
    private void limitRetryTopic(AlterConfigOp.OpType change) {
        def topic = new ConfigResource(ConfigResource.Type.TOPIC, "$TOPIC-retry-0")
        admin.incrementalAlterConfigs([(topic): [new AlterConfigOp(new ConfigEntry('max.message.bytes', '1'), change)]]).all().get()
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
            new RecordingHandler(topic: TOPIC, requests: ['DELIVER'], delays: DELAYS)
        }

        @Bean
        RequestHandler otherHandler() {
            new RecordingHandler(topic: OTHER_TOPIC, requests: ['PAID'], delays: OTHER_DELAYS)
        }
    }

    static class RecordingHandler implements RequestHandler {

        String topic
        Set<String> requests
        List<Duration> delays

        String topic() { topic }

        Set<String> requests() { requests }

        List<Duration> delays() { delays }

        void handle(String id, String request) {
            def tries = TRIES.computeIfAbsent(id) { new CopyOnWriteArrayList<Instant>() }
            tries << Instant.now()
            if (tries.size() <= FAILURES.getOrDefault(id, 0)) {
                throw FAILS_WITH[id]
            }
        }
    }
}
