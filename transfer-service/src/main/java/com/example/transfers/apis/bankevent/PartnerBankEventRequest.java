package com.example.transfers.apis.bankevent;

import com.example.transfers.config.StorableText;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankevent.BankEvent;
import com.example.transfers.models.bankevent.BankEventType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

record PartnerBankEventRequest(
        @NotBlank @Size(max = 255) @Pattern(regexp = "\\P{Cntrl}*", message = "must not contain line breaks or control characters") String eventId,
        @NotBlank @StorableText String transferId,
        @NotNull Type type,
        @Nullable @Pattern(regexp = "[A-Z0-9]{1,4}") String reasonCode)
        implements BankEventRequest {

    enum Type {
        SETTLED,
        REJECTED,
        RETURNED
    }

    @Override
    public Optional<BankEvent> toEvent() {
        BankEventType ours =
                switch (type) {
                    case SETTLED -> BankEventType.SETTLED;
                    case REJECTED -> BankEventType.REJECTED;
                    case RETURNED -> BankEventType.RETURNED;
                };
        return Optional.of(new BankEvent(Bank.PARTNER, eventId, transferId, ours, reasonCode));
    }
}
