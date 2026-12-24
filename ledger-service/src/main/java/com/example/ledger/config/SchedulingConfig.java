package com.example.ledger.config;

import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig {

    // Otherwise Spring would interrupt the writer before the server has answered the calls that it has.
    @Bean
    ThreadPoolTaskSchedulerCustomizer stopAfterTheServer() {
        return scheduler -> scheduler.setAcceptTasksAfterContextClose(true);
    }
}
