package com.example.bankproxy.models.payment;

/** How a payment ended at the bank, as a code of ISO 20022. */
public enum ResultCode {
    /** Paid. */
    ACSC,
    /** Failed. */
    RJCT
}
