package com.example.transfers.config;

import java.time.Duration;

/**
 * Make it a bean, and it runs. Of several copies of the app, one runs it at a time. The exception is an outage of Redis
 * during a run: another copy can then start before this one ends. A job that must never overlap has to check that itself.
 */
public interface Job {

    /** The same in every copy, and different from every other job that uses the same Redis. */
    String name();

    /** The time between two runs. The first one is at the start. */
    Duration every();

    WithoutRedis withoutRedis();

    /** An exception means that the run failed. It is logged and counted, and the next run tries again. */
    void run();

    /** What a copy does when Redis is down, so it cannot know whether another copy runs the job. */
    enum WithoutRedis {
        /** Every copy runs the job. For a job that may run twice, but must not stop. */
        RUN,
        /** No copy runs the job. For a job that must not run twice. */
        SKIP
    }
}
