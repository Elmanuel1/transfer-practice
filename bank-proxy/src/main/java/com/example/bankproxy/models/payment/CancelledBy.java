package com.example.bankproxy.models.payment;

/** Where a cancellation came from. */
public enum CancelledBy {
    CUSTOMER("CUST"),
    /** It was not sent in time. */
    TIME_LIMIT("TECH"),
    BANK_UNAVAILABLE("TECH"),
    /** The bank did not have it after the last send. */
    NOT_FOUND("TECH");

    private final String reasonCode;

    CancelledBy(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    /** What the bank is told, as a code of ISO 20022: the customer asked, or something technical went wrong. */
    public String reasonCode() {
        return reasonCode;
    }
}
