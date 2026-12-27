package com.example.transfers.config

import org.springframework.kafka.core.KafkaTemplate
import org.springframework.util.backoff.BackOffExecution
import spock.lang.Specification

import java.time.Duration

class RetryTopicChainSpec extends Specification {

    def "with the delays #delays, Spring uses the topics that we make"() {
        given:
        def topics = new RetryTopicChain('requests', delays)

        when:
        def spring = new RetriesConfig().requestRetries(topics, Stub(KafkaTemplate))

        then:
        topics.names() == names
        spring.destinationTopicProperties.collect { 'requests' + it.suffix() } == names
        spring.destinationTopicProperties*.delay().tail() == delays*.toMillis()

        where:
        delays                                         | names
        [Duration.ofSeconds(30), Duration.ofMinutes(3)] | ['requests', 'requests-retry-0', 'requests-retry-1']
        [Duration.ofSeconds(30)]                       | ['requests', 'requests-retry-0']
        [Duration.ofMinutes(3)] * 3                    | ['requests', 'requests-retry-0', 'requests-retry-1', 'requests-retry-2']
    }

    def "each topic is made with the partitions and copies of the settings"() {
        when:
        def made = new RetriesConfig().newRequestTopics(
                new RetryTopicChain('requests', [Duration.ofSeconds(30)]), new TopicProperties(6, 3 as short, 2)).newTopics

        then:
        made*.name() == ['requests', 'requests-retry-0']
        made.every { it.numPartitions() == 6 && it.replicationFactor() == 3 as short && it.configs() == ['min.insync.replicas': '2'] }
    }

    def "the delays stop after the last one"() {
        given:
        def delays = new RetryTopicChain('requests', [Duration.ofSeconds(30)]).backOff().start()

        expect:
        delays.nextBackOff() == 30_000
        delays.nextBackOff() == BackOffExecution.STOP
    }
}
