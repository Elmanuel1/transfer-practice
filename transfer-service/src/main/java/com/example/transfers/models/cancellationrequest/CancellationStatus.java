package com.example.transfers.models.cancellationrequest;

import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferStatus;
import org.jspecify.annotations.Nullable;

/** What the customer sees of a cancellation. ACCEPTED is not saved: the transfer is CANCELLED then. */
public enum CancellationStatus {
    REQUESTED,
    ACCEPTED,
    REJECTED;

    public static @Nullable CancellationStatus of(Transfer transfer) {
        return switch (transfer.cancellation()) {
            case null -> null;
            case REQUESTED -> transfer.status() == TransferStatus.CANCELLED ? ACCEPTED : REQUESTED;
            case REJECTED -> REJECTED;
        };
    }
}
