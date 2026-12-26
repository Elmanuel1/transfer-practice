package com.example.transfers.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** How each topic is made. A topic that exists gets the other settings when the app starts, but keeps its number of copies. */
@Validated
@ConfigurationProperties("retries.topics")
record TopicProperties(@Min(1) int partitions, @Min(1) short copies, @Min(1) int minCopiesInSync) {}
