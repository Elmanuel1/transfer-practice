package com.example.ledger.config;

/** Ends this copy of the app at once, so that another one can take over. */
@FunctionalInterface
public interface AppStop {

    void stop();
}
