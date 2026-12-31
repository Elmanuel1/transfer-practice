package com.example.bankproxy.models.message;

import com.example.bankproxy.models.message.BankMessage.CancellationReport;
import com.example.bankproxy.models.message.BankMessage.ReturnReport;
import com.example.bankproxy.models.message.BankMessage.StatusReport;
import com.example.bankproxy.models.payment.BankCancellationStatus;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.OriginalTransactionReference;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.SendReply;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** Holds a message as the table stores it: one flat row for every type. */
public record MessageRow(
        String messageId,
        String paymentId,
        String type,
        String code,
        @Nullable String reasonCode,
        @Nullable BigDecimal amount,
        @Nullable String currency,
        @Nullable String cancellationRequestId) {

    public static MessageRow from(BankMessage message) {
        OriginalTransactionReference reference = message.reference();
        String reasonCode =
                switch (message.content()) {
                    case StatusReport(SendReply.Failed(var reason)) -> reason;
                    case CancellationReport(CancellationReply.Received(BankCancellationStatus(var _, var reason))) -> reason;
                    case ReturnReport(var reason) -> reason;
                    case StatusReport _, CancellationReport _ -> null;
                };
        return new MessageRow(
                message.id(),
                message.paymentId().value(),
                MessageType.of(message.content()).name(),
                message.code(),
                reasonCode,
                reference.amount(),
                reference.currency(),
                reference.cancellationRequestId());
    }

    public BankMessage toMessage() {
        return new BankMessage(
                messageId,
                new PaymentId(paymentId),
                code,
                new OriginalTransactionReference(paymentId, amount, currency, cancellationRequestId),
                MessageType.valueOf(type).toContent(code, reasonCode));
    }
}
