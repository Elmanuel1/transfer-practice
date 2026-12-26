package com.example.transfers

import com.example.transfers.database.PostgresServer
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.MapPropertySource

import java.util.concurrent.atomic.AtomicInteger

import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME

// Every app that a test starts gets a schema of its own, unless the test names a database. Flyway creates it.
class SchemaOfItsOwn implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final AtomicInteger SCHEMAS = new AtomicInteger()

    @Override
    void initialize(ConfigurableApplicationContext app) {
        def ownSchema = new MapPropertySource('schemaOfItsOwn', settings("app_${SCHEMAS.incrementAndGet()}"))
        // Before the environment, which can have the address of a database that must not get test data.
        app.environment.propertySources.addBefore(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, ownSchema)
    }

    static Map<String, Object> settings(String schema) {
        ['spring.datasource.url': "${PostgresServer.url()}&currentSchema=$schema".toString(), 'spring.flyway.default-schema': schema]
    }
}
