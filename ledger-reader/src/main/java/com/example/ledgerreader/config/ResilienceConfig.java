package com.example.ledgerreader.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;

/** Turns on the limits of how many calls of a method run at a time. */
@Configuration
@EnableResilientMethods
class ResilienceConfig {}
