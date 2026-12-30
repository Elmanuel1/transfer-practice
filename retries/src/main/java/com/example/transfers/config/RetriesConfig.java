package com.example.transfers.config;

import java.util.List;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin.NewTopics;
import org.springframework.kafka.retrytopic.RetryTopicSchedulerWrapper;
import org.springframework.kafka.support.converter.JacksonJsonMessageConverter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Listens only in an app that has a RequestHandler, once for each of them. */
@AutoConfiguration
@ConditionalOnBean(RequestHandler.class)
@EnableKafkaRetryTopic
@EnableConfigurationProperties(TopicProperties.class)
class RetriesConfig {

    @Bean
    static RequestListenerRegistrar requestListenerRegistrar() {
        return new RequestListenerRegistrar();
    }

    @Bean
    NewTopics newRequestTopics(List<RequestHandler> handlers, TopicProperties properties) {
        return new NewTopics(handlers.stream()
                .flatMap(handler -> RetryTopicChain.of(handler).names().stream())
                .map(name -> TopicBuilder.name(name)
                        .partitions(properties.partitions())
                        .replicas(properties.copies())
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, String.valueOf(properties.minCopiesInSync()))
                        .build())
                .toArray(NewTopic[]::new));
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
