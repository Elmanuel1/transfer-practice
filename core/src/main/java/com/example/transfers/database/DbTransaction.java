package com.example.transfers.database;

/**
 * Proof that a database transaction is open. Only {@link Database} creates one, so a method that takes it cannot be
 * called outside a transaction. Use it only inside the block that received it.
 */
public final class DbTransaction {

    DbTransaction() {}
}
