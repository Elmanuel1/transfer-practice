package com.example.ledger.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AppStopConfig {

    // Without the shutdown hooks: they could wait for a thread that is broken. What is committed is safe, and PostgreSQL
    // frees the lock when the connection ends.
    @Bean
    AppStop appStop() {
        return () -> Runtime.getRuntime().halt(1);
    }
}
