package com.example.transfers.models.quote;

import com.example.transfers.exception.IdempotencyKeyReusedException;
import com.example.transfers.exception.QuoteExpiredException;
import com.example.transfers.models.bank.Bank;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What the customer asked for and what it costs. It never changes and moves no money. A transfer is created from it, once.
 * The bank is the one that would send the money. Without a bank, the receiver is one of our accounts.
 * The requested order is as the customer sent it. The other one is complete: it also has what we filled in.
 */
public record Quote(
        String id,
        String idempotencyKey,
        @Nullable Bank bank,
        TransferOrder requested,
        TransferOrder order,
        Price price,
        Instant expiresAt) {

    public void requireNotExpired(Instant now) {
        if (!now.isBefore(expiresAt)) {
            throw new QuoteExpiredException(id);
        }
    }

    public Quote replayFor(TransferOrder repeat) {
        if (!requested.equals(repeat)) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        return this;
    }
}
