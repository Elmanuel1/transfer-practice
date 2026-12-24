package com.example.transfers.database;

/** Proof that a result is saved. Only {@link Database} creates one, after the commit. */
public final class Committed<T> {

    private final T value;

    Committed(T value) {
        this.value = value;
    }

    public T value() {
        return value;
    }
}
