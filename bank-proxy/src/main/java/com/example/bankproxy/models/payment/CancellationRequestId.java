package com.example.bankproxy.models.payment;

import java.util.UUID;

/** The id of one message to the bank that asks for a cancellation. */
public record CancellationRequestId(String value) {

    static CancellationRequestId next() {
        return new CancellationRequestId(UUID.randomUUID().toString());
    }
}
