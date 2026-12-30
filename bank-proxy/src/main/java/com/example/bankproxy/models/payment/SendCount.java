package com.example.bankproxy.models.payment;

import java.time.Instant;

/** How often a payment was sent, and when. */
public record SendCount(int sends, Instant firstAt, Instant lastAt) {

    SendCount next(Instant now) {
        return new SendCount(sends + 1, firstAt, now);
    }
}
