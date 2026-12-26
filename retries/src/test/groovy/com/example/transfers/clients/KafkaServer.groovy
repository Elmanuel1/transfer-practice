package com.example.transfers.clients

import org.testcontainers.kafka.KafkaContainer

// One Kafka in Docker for all the tests of a module. Testcontainers removes it when the JVM ends, also when it is killed.
class KafkaServer {

    private static final long MEMORY = 1024L * 1024 * 1024

    private static final KafkaContainer CONTAINER = new KafkaContainer('apache/kafka:4.4.0')
            .withCreateContainerCmdModifier { it.hostConfig.withMemory(MEMORY).withMemorySwap(MEMORY) }

    static {
        CONTAINER.start()
    }

    static String getAddress() {
        CONTAINER.bootstrapServers
    }
}
