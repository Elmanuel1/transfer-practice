package com.example.transfers.database;

import java.time.Duration;

/** Proof that a value is saved: only {@link Database} creates one, after the commit. */
public final class Committed<T> {

    private final T value;
    private final long startedAt;

    Committed(T value, long startedAt) {
        this.value = value;
        this.startedAt = startedAt;
    }

    public T value() {
        return value;
    }

    /** Counted from before the transaction, so a slow commit does not make it look younger. */
    public Duration age() {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }
}
