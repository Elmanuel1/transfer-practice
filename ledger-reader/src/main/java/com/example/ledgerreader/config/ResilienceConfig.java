package com.example.ledgerreader.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;

/** Turns on {@code @ConcurrencyLimit}. */
@Configuration
@EnableResilientMethods
class ResilienceConfig {}
