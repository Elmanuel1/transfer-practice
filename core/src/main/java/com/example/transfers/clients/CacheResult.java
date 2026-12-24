package com.example.transfers.clients;

import com.example.transfers.models.exchangerate.ExchangeRate;

/** What the cache answered. That it is down is an answer too, so a caller has to deal with it. */
public sealed interface CacheResult {

    sealed interface Read extends CacheResult {}

    sealed interface Write extends CacheResult {}

    record Found(ExchangeRate rate) implements Read {}

    record Missing() implements Read {}

    /** Someone else wrote it, or an earlier version of the app. The cache itself works. */
    record Unreadable(RuntimeException cause) implements Read {}

    record Done() implements Write {}

    record Unavailable(RuntimeException cause) implements Read, Write {}
}
