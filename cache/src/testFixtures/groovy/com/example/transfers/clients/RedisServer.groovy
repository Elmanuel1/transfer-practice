package com.example.transfers.clients

import org.testcontainers.containers.GenericContainer

// One Redis in Docker for all the tests of a module. Testcontainers removes it when the JVM ends, also when it is killed.
class RedisServer {

    private static final int PORT = 6379
    private static final long MEMORY = 128L * 1024 * 1024

    private static final GenericContainer CONTAINER = new GenericContainer('redis:8-alpine')
            .withExposedPorts(PORT)
            .withCreateContainerCmdModifier { it.hostConfig.withMemory(MEMORY).withMemorySwap(MEMORY) }

    static {
        CONTAINER.start()
    }

    static String getHost() {
        CONTAINER.host
    }

    static int getPort() {
        CONTAINER.getMappedPort(PORT)
    }
}
