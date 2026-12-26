package com.example.ledger.apis.ledger;

/** Says why a batch was not saved. */
enum BatchFailure {
    REQUEST_FAILED,
    BALANCE_CHANGED,
    SAVE_FAILED,
    // After these three, this instance is not the writer any more.
    CONNECTION_LOST,
    LOCK_LOST,
    JAVA_ERROR
}
