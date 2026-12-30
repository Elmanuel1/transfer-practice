package com.example.bankproxy.models.payment;

import java.time.Instant;

/** How often a payment was sent, and when. */
public record SendCount(int sends, Instant firstAt, Instant lastAt) {

    /** The table allows no more. */
    public static final int MOST = 3;

    SendCount next(Instant now) {
        return new SendCount(sends + 1, firstAt, now);
    }
}
