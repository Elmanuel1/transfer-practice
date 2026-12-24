package com.example.transfers.apis.transfer;

import com.example.transfers.apis.quote.QuoteResponse;
import com.example.transfers.models.bankevent.ReasonCodes;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** The rate and the received amount are the ones that were used. The quote has the ones that were promised. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record TransferResponse(
        String id,
        TransferStatus status,
        ReasonCodes.@Nullable Failure failure,
        BigDecimal exchangeRate,
        BigDecimal receivedAmount,
        QuoteResponse quote) {

    static TransferResponse from(Transfer transfer, ReasonCodes reasonCodes) {
        return new TransferResponse(
                transfer.id(),
                transfer.status(),
                reasonCodes.failureOf(transfer),
                transfer.price().exchangeRate().stripTrailingZeros(),
                transfer.price().receivedAmount(),
                QuoteResponse.from(transfer.quote()));
    }
}
