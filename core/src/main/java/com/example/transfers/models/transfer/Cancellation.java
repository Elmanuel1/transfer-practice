package com.example.transfers.models.transfer;

/** The customer asked to cancel. Without an answer yet it is REQUESTED, and it stays that when the transfer becomes CANCELLED. */
public enum Cancellation {
    REQUESTED,
    REJECTED
}
