package com.example.transfers.apis.transfer;

import com.example.transfers.apis.quote.QuoteResponse;
import com.example.transfers.models.reasoncode.ReasonCodeCatalog;
import com.example.transfers.models.cancellationrequest.CancellationStatus;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** The rate and the received amount are the ones that were used. The quote has the ones that were promised. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransferResponse(
        String id,
        TransferStatus status,
        ReasonCodeCatalog.@Nullable Failure failure,
        @Nullable CancellationStatus cancellation,
        BigDecimal exchangeRate,
        BigDecimal receivedAmount,
        QuoteResponse quote) {

    public static TransferResponse from(Transfer transfer, ReasonCodeCatalog reasonCodes) {
        return new TransferResponse(
                transfer.id(),
                // The money may be taken already, although nobody confirmed it. The customer sees that we work on it.
                transfer.status() == TransferStatus.PENDING ? TransferStatus.IN_PROGRESS : transfer.status(),
                reasonCodes.failureOf(transfer),
                CancellationStatus.of(transfer),
                transfer.price().exchangeRate().stripTrailingZeros(),
                transfer.price().receivedAmount(),
                QuoteResponse.from(transfer.quote()));
    }
}
