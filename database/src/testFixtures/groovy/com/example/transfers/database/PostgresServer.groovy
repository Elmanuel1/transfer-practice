package com.example.transfers.database

import org.postgresql.ds.PGSimpleDataSource
import org.testcontainers.images.builder.Transferable
import org.testcontainers.postgresql.PostgreSQLContainer

import javax.sql.DataSource

// One PostgreSQL in Docker for all the tests of a module. Testcontainers removes it when the JVM ends, also when it is killed.
class PostgresServer {

    /** The only user that needs a password. */
    static final String USER_WITH_PASSWORD = 'user_with_password'

    private static final String ACCESS = """
        local all all trust
        host all $USER_WITH_PASSWORD all scram-sha-256
        host all all all trust
        """.stripIndent()
    private static final long MEMORY = 512L * 1024 * 1024

    private static final PostgreSQLContainer CONTAINER = new PostgreSQLContainer('postgres:17-alpine')
            .withUsername('postgres')
            .withCopyToContainer(Transferable.of(ACCESS), '/etc/pg_hba.conf')
            .withCommand('postgres', '-c', 'hba_file=/etc/pg_hba.conf', '-c', 'fsync=off', '-c', 'max_connections=300')
            .withCreateContainerCmdModifier { it.hostConfig.withMemory(MEMORY).withMemorySwap(MEMORY) }

    static {
        CONTAINER.start()
    }

    static int getPort() {
        CONTAINER.firstMappedPort
    }

    static String url(String user = 'postgres', String database = 'postgres', int port = getPort()) {
        "jdbc:postgresql://$CONTAINER.host:$port/$database?user=$user"
    }

    static DataSource dataSource(String database = 'postgres') {
        new PGSimpleDataSource(url: url('postgres', database))
    }
}
