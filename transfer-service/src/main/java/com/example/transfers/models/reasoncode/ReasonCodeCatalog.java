package com.example.transfers.models.reasoncode;

import com.example.transfers.models.transfer.BankTransfer;
import com.example.transfers.models.transfer.CancelledTransfer;
import com.example.transfers.models.transfer.CompletedTransfer;
import com.example.transfers.models.transfer.ScheduledTransfer;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingForBank;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The ISO 20022 lists. A rejection and a return have a list each, and one code can mean something else in the other. */
public record ReasonCodeCatalog(Map<String, String> rejections, Map<String, String> returns) {

    private static final Failure RATE_CHANGED =
            new Failure("RATE_CHANGED", "The exchange rate fell by more than maxRateChangePercent");

    // ISO 20022: cancellation requested by the debtor.
    private static final String CANCELLED_BY_CUSTOMER = "CUST";

    public ReasonCodeCatalog {
        rejections = Map.copyOf(rejections);
        returns = Map.copyOf(returns);
    }

    /** Null when the transfer did not fail, or the bank gave no reason. RATE_CHANGED is ours, so it is not on a list. */
    public @Nullable Failure failureOf(Transfer transfer) {
        return switch (transfer) {
            case BankTransfer.Rejected rejected -> failure(rejected.reasonCode(), rejections);
            case BankTransfer.Returned returned -> failure(returned.reasonCode(), returns);
            case CancelledTransfer cancelled when cancelled.cancellation() != null -> failure(CANCELLED_BY_CUSTOMER, rejections);
            case CancelledTransfer _ -> RATE_CHANGED;
            case BankTransfer.InProgress _,
                    BankTransfer.ReturnedEarly _,
                    BankTransfer.Settled _,
                    ScheduledTransfer _,
                    CompletedTransfer _,
                    WaitingForBank _,
                    WaitingTransfer _ -> null;
        };
    }

    // A code we do not know is still shown: a new one from ISO must not stop the money.
    private static @Nullable Failure failure(@Nullable String code, Map<String, String> list) {
        return code == null ? null : new Failure(code, list.get(code));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Failure(String code, @Nullable String description) {}
}
