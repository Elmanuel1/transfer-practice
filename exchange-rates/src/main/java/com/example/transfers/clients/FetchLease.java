package com.example.transfers.clients;

import org.springframework.lang.CheckReturnValue;

/** Lets one copy of this app fetch at a time. It is never given back: it ends just before the next fetch is due. */
@CheckReturnValue
public interface FetchLease {

    Result take();

    sealed interface Result {

        record Taken() implements Result {}

        record HeldByAnotherCopy() implements Result {}

        record Unavailable(RuntimeException cause) implements Result {}
    }
}
