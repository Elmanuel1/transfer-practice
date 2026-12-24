package com.example.transfers.config;

/** Of several copies of an app, the one that gets the lease runs the job this time. */
public interface JobLease {

    void run(Runnable job);

    /** What a copy does when it cannot ask for the lease. */
    enum WithoutRedis {
        /** Every copy runs the job. For a job that may run twice, but must not stop. */
        RUN,
        /** No copy runs the job. For a job that must not run twice. */
        SKIP
    }
}
