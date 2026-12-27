package com.example.transfers.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin.NewTopics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationBuilder;
import org.springframework.kafka.retrytopic.RetryTopicSchedulerWrapper;
import org.springframework.kafka.retrytopic.SameIntervalTopicReuseStrategy;
import org.springframework.kafka.support.converter.JacksonJsonMessageConverter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Listens only in an app that has a RequestHandler. */
@AutoConfiguration
@ConditionalOnBean(RequestHandler.class)
@EnableKafkaRetryTopic
@EnableConfigurationProperties(TopicProperties.class)
class RetriesConfig {

    @Bean
    RetryTopicChain requestTopics(RequestHandler handler) {
        return new RetryTopicChain(handler.topic(), handler.delays());
    }

    @Bean
    RequestListener requestListener(RequestHandler handler, RetryTopicChain requestTopics, Metrics metrics) {
        return new RequestListener(handler, requestTopics.names(), metrics);
    }

    @Bean
    NewTopics newRequestTopics(RetryTopicChain requestTopics, TopicProperties properties) {
        return new NewTopics(requestTopics.names().stream()
                .map(name -> TopicBuilder.name(name)
                        .partitions(properties.partitions())
                        .replicas(properties.copies())
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, String.valueOf(properties.minCopiesInSync()))
                        .build())
                .toArray(NewTopic[]::new));
    }

    // No topic for failed messages: the row still waits, so the job that asks finds it.
    @Bean
    RetryTopicConfiguration requestRetries(RetryTopicChain requestTopics, KafkaTemplate<?, ?> kafka) {
        return RetryTopicConfigurationBuilder.newInstance()
                .includeTopic(requestTopics.main())
                .maxAttempts(requestTopics.names().size())
                .customBackoff(requestTopics.backOff())
                .suffixTopicsWithIndexValues()
                .sameIntervalTopicReuseStrategy(SameIntervalTopicReuseStrategy.MULTIPLE_TOPICS)
                .doNotAutoCreateRetryTopics()
                .doNotConfigureDlt()
                .create(kafka);
    }

    @Bean
    JacksonJsonMessageConverter requestConverter() {
        return new JacksonJsonMessageConverter();
    }

    // Spring wakes a topic with it when its next message is due.
    @Bean
    RetryTopicSchedulerWrapper retryTopicScheduler() {
        return new RetryTopicSchedulerWrapper(new ThreadPoolTaskScheduler());
    }
}
