package com.example.transfers.models.bankevent;

import com.example.transfers.exception.BankEventIdReusedException;

/** What we keep of an event that a bank reported. The reason is saved with the transfer. */
public record RecordedBankEvent(String transferId, BankEventType type) {

    /** A bank can send an event again, but it cannot use the same id for another one. */
    public void requireRepeatedBy(BankEvent event) {
        if (!equals(new RecordedBankEvent(event.transferId(), event.type()))) {
            throw new BankEventIdReusedException(event.transferId(), event.bank().name(), event.eventId(), null);
        }
    }
}
