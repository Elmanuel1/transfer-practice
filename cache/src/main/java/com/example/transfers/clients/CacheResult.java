package com.example.transfers.clients;

/** What a cache answered. That it is down is an answer too, so a caller has to deal with it. */
public sealed interface CacheResult {

    sealed interface Read<T> extends CacheResult {}

    sealed interface Write extends CacheResult {}

    record Found<T>(T value) implements Read<T> {}

    record Missing<T>() implements Read<T> {}

    /** Someone else wrote it, or another version of the app. The cache itself works. */
    record Unreadable<T>(RuntimeException cause) implements Read<T> {}

    record Done() implements Write {}

    record Unavailable<T>(RuntimeException cause) implements Read<T>, Write {}
}
