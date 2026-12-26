package com.example.ledger.exception;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Fails a call in a way that tells the caller to send the same request again. */
@Getter
public final class UnansweredException extends StatusRuntimeException {

    private final UnansweredReason reason;

    @Getter
    @RequiredArgsConstructor
    public enum UnansweredReason {
        NOT_THE_WRITER("This instance is not the writer"),
        QUEUE_FULL("Too many requests wait"),
        CALLER_GONE("The caller did not wait"),
        NOT_SAVED("No answer. Send the same request again"),
        FAILED("No answer. Send the same request again");

        private final String description;
    }

    public UnansweredException(UnansweredReason reason) {
        super(Status.UNAVAILABLE.withDescription(reason.getDescription()));
        this.reason = reason;
    }
}
