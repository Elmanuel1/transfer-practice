package com.example.transfers.apis.bankevent;

import com.example.transfers.config.StorableText;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankevent.BankEvent;
import com.example.transfers.models.bankevent.BankEventType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** North Bank reports every step of a payment, and names us by the reference that we gave it: our transfer id. */
record NorthBankEventRequest(
        @NotBlank @Size(max = 255) @Pattern(regexp = "\\P{Cntrl}*", message = "must not contain line breaks or control characters") String notificationId, @NotNull @Valid Payment payment)
        implements BankEventRequest {

    record Payment(
            @NotBlank @StorableText String reference,
            @NotNull Status status,
            @Nullable @Pattern(regexp = "[A-Z0-9]{1,4}") String reasonCode) {}

    enum Status {
        RECEIVED,
        PROCESSING,
        COMPLETED,
        DECLINED,
        CANCELLED,
        SENT_BACK
    }

    @Override
    public Optional<BankEvent> toEvent() {
        return switch (payment.status()) {
            case RECEIVED, PROCESSING -> Optional.empty();
            case COMPLETED -> Optional.of(event(BankEventType.SETTLED));
            case DECLINED, CANCELLED -> Optional.of(event(BankEventType.REJECTED));
            case SENT_BACK -> Optional.of(event(BankEventType.RETURNED));
        };
    }

    private BankEvent event(BankEventType type) {
        return new BankEvent(Bank.NORTH, notificationId, payment.reference(), type, payment.reasonCode());
    }
}
