package com.example.transfers

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry

import java.time.Duration

// A PostgreSQL with the tables and the test customers, where an app logs in as a user with only the permissions it needs.
class PostgresDatabase {

    private static final EmbeddedPostgres SERVER = EmbeddedPostgres.builder().setPGStartupWait(Duration.ofSeconds(60)).start()

    // As the owner of the tables.
    static final JdbcClient OWNER = JdbcClient.create(SERVER.postgresDatabase)

    static void useAs(String user, DynamicPropertyRegistry settings, List<String> permissions) {
        Flyway.configure().dataSource(SERVER.postgresDatabase).placeholders([stored: 'STORED'])
                .locations('classpath:db/migration', 'classpath:db/testdata').load().migrate()
        OWNER.sql("CREATE ROLE $user LOGIN".toString()).update()
        permissions.each { OWNER.sql("GRANT $it TO $user".toString()).update() }
        settings.add('spring.datasource.url') { SERVER.getJdbcUrl(user, 'postgres') }
        settings.add('spring.datasource.username') { user }
        settings.add('spring.datasource.password') { '' }
        settings.add('spring.flyway.enabled') { false }
    }
}
