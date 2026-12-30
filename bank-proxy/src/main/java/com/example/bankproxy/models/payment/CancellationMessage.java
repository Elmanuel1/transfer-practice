package com.example.bankproxy.models.payment;

import java.time.Instant;

/**
 * A request as the bank gets it. A repeat is the same message.
 *
 * @param number 1, or 2 when the bank said that it never had the payment, and then had it
 * @param reasonCode why the payment should be cancelled, as a code of ISO 20022
 */
public record CancellationMessage(CancellationRequestId id, int number, String reasonCode, Instant sentAt) {

    static CancellationMessage first(CancelledBy requestedBy, Instant now) {
        return new CancellationMessage(CancellationRequestId.next(), 1, requestedBy.reasonCode(), now);
    }

    CancellationMessage second(Instant now) {
        return new CancellationMessage(CancellationRequestId.next(), 2, reasonCode, now);
    }
}
