package com.example.transfers.config

import org.springframework.kafka.core.KafkaTemplate
import spock.lang.Specification

import java.time.Duration

class RetryTopicChainSpec extends Specification {

    def "with the delays #delays, Spring uses the topics that we make"() {
        given:
        def topics = new RetryTopicChain('requests', delays)

        when:
        def spring = topics.toConfiguration(Stub(KafkaTemplate))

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

    def "each topic of every handler is made with the partitions and copies of the settings"() {
        when:
        def made = new RetriesConfig().newRequestTopics(
                [handler('requests', [Duration.ofSeconds(30)]), handler('results', [Duration.ofSeconds(5)] * 2)], new TopicProperties(6, 3 as short, 2)).newTopics

        then:
        made*.name() == ['requests', 'requests-retry-0', 'results', 'results-retry-0', 'results-retry-1']
        made.every { it.numPartitions() == 6 && it.replicationFactor() == 3 as short && it.configs() == ['min.insync.replicas': '2'] }
    }

    private RequestHandler handler(String name, List<Duration> waits) {
        Stub(RequestHandler) {
            topic() >> name
            delays() >> waits
        }
    }
}
