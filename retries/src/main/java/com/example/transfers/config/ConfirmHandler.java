package com.example.transfers.config;

import java.time.Instant;
import java.util.Set;

/** Make it a bean, and the app asks again and again what became of the requests that wait for long. */
public interface ConfirmHandler {

    /** The names of the requests. Each one gets a metric for the ones past their limit. */
    Set<String> requests();

    /** How many of these requests have waited since before the moment for their kind: the ones that take money can wait for longer. */
    int countOverdue(String request, Instant takesMoneyBefore, Instant recordsResultBefore);

    /**
     * Asks for every request that has waited since before this moment, and saves the answers.
     *
     * @param closeBefore a first request from before this moment is refused for good when nobody has it
     * @param size how many to ask for in one call
     */
    void confirm(Instant waitingSince, Instant closeBefore, int size);
}
