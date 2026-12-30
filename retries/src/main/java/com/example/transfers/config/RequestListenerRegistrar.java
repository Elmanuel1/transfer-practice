package com.example.transfers.config;

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;

/** Adds a listener for each handler, with the topics and delays of that handler. Spring finds only listeners that are beans. */
class RequestListenerRegistrar implements BeanDefinitionRegistryPostProcessor {

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        ConfigurableListableBeanFactory beans = (ConfigurableListableBeanFactory) registry;
        for (String name : beans.getBeanNamesForType(RequestHandler.class, true, false)) {
            registry.registerBeanDefinition(
                    name + "Listener",
                    BeanDefinitionBuilder.genericBeanDefinition(
                                    RequestListener.class,
                                    () -> new RequestListener(beans.getBean(name, RequestHandler.class), beans.getBean(Metrics.class)))
                            .getBeanDefinition());
            registry.registerBeanDefinition(
                    name + "Retries",
                    BeanDefinitionBuilder.genericBeanDefinition(
                                    RetryTopicConfiguration.class,
                                    () -> RetryTopicChain.of(beans.getBean(name, RequestHandler.class))
                                            .toConfiguration(beans.getBean(KafkaTemplate.class)))
                            .getBeanDefinition());
        }
    }
}
