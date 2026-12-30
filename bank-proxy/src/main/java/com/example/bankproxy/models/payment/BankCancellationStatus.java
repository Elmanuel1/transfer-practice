package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** The status that the bank gives a cancellation request, as codes of ISO 20022, camt.029. */
public record BankCancellationStatus(Code code, @Nullable String reasonCode) {

    private static final String NEVER_RECEIVED = "NOOR";

    static final BankCancellationStatus NEVER_HAD_IT = new BankCancellationStatus(Code.RJCR, NEVER_RECEIVED);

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
