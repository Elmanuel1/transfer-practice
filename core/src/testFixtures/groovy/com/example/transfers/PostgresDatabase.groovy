package com.example.transfers

import com.example.transfers.database.PostgresServer
import org.flywaydb.core.Flyway
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry

// A PostgreSQL with the tables and the test customers, where an app logs in as a user with only the permissions it needs.
class PostgresDatabase {

    // As the owner of the tables.
    static final JdbcClient OWNER = JdbcClient.create(PostgresServer.dataSource())

    static void useAs(String user, DynamicPropertyRegistry settings, List<String> permissions) {
        Flyway.configure().dataSource(PostgresServer.dataSource()).placeholders([stored: 'STORED'])
                .locations('classpath:db/migration', 'classpath:db/testdata').load().migrate()
        OWNER.sql("CREATE ROLE $user LOGIN".toString()).update()
        permissions.each { OWNER.sql("GRANT $it TO $user".toString()).update() }
        settings.add('spring.datasource.url') { PostgresServer.url(user) }
        settings.add('spring.datasource.username') { user }
        settings.add('spring.datasource.password') { '' }
        settings.add('spring.flyway.enabled') { false }
    }
}
