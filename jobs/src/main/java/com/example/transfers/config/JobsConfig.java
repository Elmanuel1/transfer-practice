package com.example.transfers.config;

import com.example.transfers.exception.DuplicateJobNameException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** Schedules every Job of the app. It can have none. */
@Configuration
@EnableScheduling
@RequiredArgsConstructor
class JobsConfig implements SchedulingConfigurer {

    private final ObjectProvider<Job> allJobs;
    private final StringRedisTemplate redis;
    private final Metrics metrics;

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        List<Job> jobs = allJobs.stream().toList();
        List<String> names = jobs.stream().map(Job::name).toList();
        if (names.stream().distinct().count() < names.size()) {
            throw new DuplicateJobNameException(names);
        }
        jobs.forEach(job -> registrar.addFixedDelayTask(new JobRunner(redis, metrics, job), job.every()));
    }
}
