package com.example.ledger.apis.ledger;

/** Why a batch was not saved. After the last three, this instance is not the writer any more. */
enum BatchFailure {
    REQUEST_FAILED,
    BALANCE_CHANGED,
    SAVE_FAILED,
    CONNECTION_LOST,
    LOCK_LOST,
    JAVA_ERROR
}
