package com.example.bankproxy.models.message;

import com.example.bankproxy.exception.InvalidMessageException;
import com.example.bankproxy.models.message.BankMessage.CancellationReport;
import com.example.bankproxy.models.message.BankMessage.Content;
import com.example.bankproxy.models.message.BankMessage.ReturnReport;
import com.example.bankproxy.models.message.BankMessage.StatusReport;
import com.example.bankproxy.models.payment.BankCancellationStatus;
import com.example.bankproxy.models.payment.BankCancellationStatus.Code;
import com.example.bankproxy.models.payment.BankReply;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.SendReply;
import org.jspecify.annotations.Nullable;

// The table keeps these names.
/** Says what a message means, whatever code its bank uses for it. */
public enum MessageType {
    PAYMENT_PAID,
    PAYMENT_FAILED,
    PAYMENT_IN_PROGRESS,
    PAYMENT_STATUS_UNKNOWN,
    CANCELLATION_ACCEPTED,
    CANCELLATION_REJECTED,
    CANCELLATION_PENDING,
    CANCELLATION_STATUS_UNKNOWN,
    MONEY_RETURNED;

    static MessageType of(Content content) {
        return switch (content) {
            case StatusReport(SendReply.Paid _) -> PAYMENT_PAID;
            case StatusReport(SendReply.Failed _) -> PAYMENT_FAILED;
            case StatusReport(SendReply.InProgress _) -> PAYMENT_IN_PROGRESS;
            case StatusReport(BankReply.UnknownCode _) -> PAYMENT_STATUS_UNKNOWN;
            case CancellationReport(CancellationReply.Received(BankCancellationStatus(var code, var _))) ->
                switch (code) {
                    case CNCL -> CANCELLATION_ACCEPTED;
                    case RJCR -> CANCELLATION_REJECTED;
                    case PDCR -> CANCELLATION_PENDING;
                };
            case CancellationReport(BankReply.UnknownCode _) -> CANCELLATION_STATUS_UNKNOWN;
            case ReturnReport _ -> MONEY_RETURNED;
            case StatusReport(BankReply.NoAnswer _), CancellationReport(BankReply.NoAnswer _) -> throw new InvalidMessageException();
        };
    }

    Content toContent(String code, @Nullable String reasonCode) {
        return switch (this) {
            case PAYMENT_PAID -> new StatusReport(new SendReply.Paid());
            case PAYMENT_FAILED -> new StatusReport(new SendReply.Failed(reasonCode));
            case PAYMENT_IN_PROGRESS -> new StatusReport(new SendReply.InProgress());
            case PAYMENT_STATUS_UNKNOWN -> new StatusReport(new BankReply.UnknownCode(code));
            case CANCELLATION_ACCEPTED -> new CancellationReport(CancellationReply.of(Code.CNCL, reasonCode));
            case CANCELLATION_REJECTED -> new CancellationReport(CancellationReply.of(Code.RJCR, reasonCode));
            case CANCELLATION_PENDING -> new CancellationReport(CancellationReply.of(Code.PDCR, reasonCode));
            case CANCELLATION_STATUS_UNKNOWN -> new CancellationReport(new BankReply.UnknownCode(code));
            case MONEY_RETURNED -> new ReturnReport(reasonCode);
        };
    }
}
