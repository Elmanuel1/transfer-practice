package com.example.transfers.services.bankevent;

import com.example.transfers.models.bankevent.BankEvent;

public interface BankEventService {

    /** Applies what a bank reported to its transfer, once: a repeated event changes nothing. */
    void receive(BankEvent event);
}
