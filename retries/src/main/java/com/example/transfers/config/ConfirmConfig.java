package com.example.transfers.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Asks only in an app that has a ConfirmHandler. */
@AutoConfiguration
@ConditionalOnBean(ConfirmHandler.class)
@EnableConfigurationProperties(ConfirmProperties.class)
class ConfirmConfig {

    @Bean
    ConfirmJob confirmJob(ConfirmHandler handler, ConfirmProperties properties, Metrics metrics) {
        return new ConfirmJob(handler, properties, metrics);
    }
}
