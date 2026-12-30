package com.example.bankproxy.exception;

import java.time.Duration;

public class TimeLimitException extends RuntimeException {

    public TimeLimitException(Duration longestCall, Duration claimFor, Duration notFoundCountsAfter) {
        super("send-valid-for, connect-timeout and answer-timeout together (%s) must be shorter than claim-for (%s), and that shorter than not-found-counts-after (%s)"
                .formatted(longestCall, claimFor, notFoundCountsAfter));
    }
}
