package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.models.payment.BankCancellationStatus.Code;
import com.example.bankproxy.models.payment.BankReply;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.OriginalTransactionReference;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StatusReply;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** What the fictional bank says about a payment, in a response and in a message. It can leave out each part. Its codes are those of ISO 20022, and NOT_FOUND. */
record StatusBody(
        @Nullable String paymentId,
        @Nullable BigDecimal amount,
        @Nullable String currency,
        @Nullable String cancellationRequestId,
        @Nullable String status,
        @Nullable String reasonCode) {

    static final StatusBody EMPTY = new StatusBody(null, null, null, null, null, null);

    OriginalTransactionReference toReference() {
        return new OriginalTransactionReference(paymentId, amount, currency, cancellationRequestId);
    }

    SendReply toSendReply() {
        return switch (status) {
            case null -> new BankReply.NoAnswer();
            case "ACSC" -> new SendReply.Paid();
            case "RJCT" -> new SendReply.Failed(reasonCode);
            case "PDNG" -> new SendReply.InProgress();
            default -> new BankReply.UnknownCode(status);
        };
    }

    StatusReply toStatusReply() {
        return switch (status) {
            case null -> new BankReply.NoAnswer();
            case "ACSC" -> new StatusReply.Paid();
            case "RJCT" -> new StatusReply.Failed(reasonCode);
            case "PDNG" -> new StatusReply.InProgress();
            case "NOT_FOUND" -> new StatusReply.NotFound();
            default -> new BankReply.UnknownCode(status);
        };
    }

    CancellationReply toCancellationReply() {
        return switch (status) {
            case null -> new BankReply.NoAnswer();
            case "CNCL" -> CancellationReply.of(Code.CNCL, reasonCode);
            case "RJCR" -> CancellationReply.of(Code.RJCR, reasonCode);
            case "PDCR" -> CancellationReply.of(Code.PDCR, reasonCode);
            default -> new BankReply.UnknownCode(status);
        };
    }
}
