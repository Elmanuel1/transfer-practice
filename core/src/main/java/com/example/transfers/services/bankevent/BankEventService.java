package com.example.transfers.services.bankevent;

import com.example.transfers.models.bankevent.BankEvent;
import java.time.Instant;

public interface BankEventService {

    /**
     * Saves what a bank reported, together with what the transfer asks the ledger because of it. The money moves later. A
     * repeated event changes nothing.
     */
    void receive(BankEvent event, Instant now);
}
