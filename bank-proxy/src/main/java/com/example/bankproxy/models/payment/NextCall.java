package com.example.bankproxy.models.payment;

import java.time.Instant;

/** What the bank is asked next, and when. */
public record NextCall(Kind kind, Instant at) {

    public enum Kind {
        SEND,
        FIND_STATUS,
        REQUEST_CANCELLATION
    }

    static NextCall send(Instant at) {
        return new NextCall(Kind.SEND, at);
    }

    static NextCall findStatus(Instant at) {
        return new NextCall(Kind.FIND_STATUS, at);
    }

    static NextCall requestCancellation(Instant at) {
        return new NextCall(Kind.REQUEST_CANCELLATION, at);
    }
}
