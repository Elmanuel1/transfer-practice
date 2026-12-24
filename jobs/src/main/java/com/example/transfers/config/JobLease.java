package com.example.transfers.config;

import org.springframework.lang.CheckReturnValue;

/** Of several copies of an app, the one that takes the lease runs the job this time. */
@CheckReturnValue
public interface JobLease {

    /** It is never given back: it ends just before the job is due again. */
    Result take();

    sealed interface Result {

        record Taken() implements Result {}

        record HeldByAnotherCopy() implements Result {}

        /** The job decides: skip its turn, or run although another copy may run too. */
        record Unavailable(RuntimeException cause) implements Result {}
    }
}
