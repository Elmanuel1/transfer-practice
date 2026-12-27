package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** What the bank said to a cancellation request, as codes of ISO 20022. */
public record CancellationAnswer(Code code, @Nullable String reasonCode) {

    private static final String NEVER_RECEIVED = "NOOR";

    static final CancellationAnswer NEVER_HAD_IT = new CancellationAnswer(Code.RJCR, NEVER_RECEIVED);

    public enum Code {
        /** Cancelled. */
        CNCL,
        /** Refused. */
        RJCR,
        /** Not decided yet. */
        PDCR
    }

    boolean neverHadThePayment() {
        return code == Code.RJCR && NEVER_RECEIVED.equals(reasonCode);
    }
}
