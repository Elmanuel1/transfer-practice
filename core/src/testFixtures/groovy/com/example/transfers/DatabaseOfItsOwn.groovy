package com.example.transfers

import com.example.transfers.database.PostgresServer
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.MapPropertySource

import java.util.concurrent.atomic.AtomicInteger

import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME

// Every app that a test starts gets a database of its own. It stays empty when the test names another one. A schema would not
// do: a publication belongs to the whole database, so the migrations can run only once in each.
class DatabaseOfItsOwn implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final AtomicInteger DATABASES = new AtomicInteger()

    @Override
    void initialize(ConfigurableApplicationContext app) {
        def ownDatabase = new MapPropertySource('databaseOfItsOwn', create("app_${DATABASES.incrementAndGet()}"))
        // Before the environment, which can have the address of a database that must not get test data.
        app.environment.propertySources.addBefore(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, ownDatabase)
    }

    /** Returns the settings of an app that uses the new database. */
    static Map<String, Object> create(String database) {
        PostgresDatabase.OWNER.sql("CREATE DATABASE $database".toString()).update()
        String url = PostgresServer.url('postgres', database)
        // Flyway gets connections of its own, as in a deployment, because an app can have a pool of only one.
        ['spring.datasource.url': url, 'spring.flyway.url': url, 'spring.flyway.user': 'postgres']
    }
}
