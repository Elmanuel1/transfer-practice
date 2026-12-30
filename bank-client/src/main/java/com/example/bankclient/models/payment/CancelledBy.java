package com.example.bankclient.models.payment;

/** Why a payment was cancelled. */
public enum CancelledBy {
    CUSTOMER,
    /** It was not sent in time. */
    TIME_LIMIT,
    /** The bank could not be reached. */
    BANK_UNAVAILABLE,
    /** The bank did not have it after the last send. */
    NOT_FOUND
}
