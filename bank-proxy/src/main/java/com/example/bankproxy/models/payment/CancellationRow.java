package com.example.bankproxy.models.payment;

import com.example.bankproxy.models.payment.CancellationState.Accepted;
import com.example.bankproxy.models.payment.CancellationState.NeverArrived;
import com.example.bankproxy.models.payment.CancellationState.Rejected;
import com.example.bankproxy.models.payment.CancellationState.Sent;
import com.example.bankproxy.models.payment.CancellationState.Undecided;
import com.example.bankproxy.models.payment.CancellationState.Unsent;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A cancellation request as the table stores it. Without a requester there is none. */
public record CancellationRow(
        String paymentId,
        @Nullable String requestedBy,
        @Nullable String cancellationStatus,
        @Nullable String cancellationReasonCode,
        @Nullable String answer,
        @Nullable String answerReasonCode,
        int messages,
        @Nullable String messageId,
        @Nullable OffsetDateTime requestedAt,
        @Nullable OffsetDateTime sentAt,
        @Nullable OffsetDateTime decidedAt) {

    /** Of the table c. The table of the payments has a status and a reason too. */
    public static final String COLUMNS =
            """
            c.payment_id, c.requested_by, c.status AS cancellation_status, c.reason_code AS cancellation_reason_code, c.answer,
            c.answer_reason_code, COALESCE(c.messages, 0) AS messages, c.message_id, c.requested_at, c.sent_at, c.decided_at
            """;

    public static CancellationRow from(PaymentId id, CancellationRequest request) {
        CancellationState state = request.state();
        CancellationMessage message = state.message();
        BankCancellationStatus bankStatus = state.bankStatus();
        Instant decidedAt =
                switch (state) {
                    case Accepted accepted -> accepted.decidedAt();
                    case Rejected rejected -> rejected.decidedAt();
                    case Unsent _, Sent _, Undecided _, NeverArrived _ -> null;
                };
        return new CancellationRow(
                id.value(),
                request.requestedBy().name(),
                state.status().name(),
                message == null ? request.requestedBy().reasonCode() : message.reasonCode(),
                bankStatus == null ? null : bankStatus.code().name(),
                bankStatus == null ? null : bankStatus.reasonCode(),
                message == null ? 0 : message.number(),
                message == null ? null : message.id().value(),
                request.requestedAt().atOffset(ZoneOffset.UTC),
                message == null ? null : message.sentAt().atOffset(ZoneOffset.UTC),
                decidedAt == null ? null : decidedAt.atOffset(ZoneOffset.UTC));
    }

    public @Nullable CancellationRequest toRequest() {
        if (requestedBy == null) {
            return null;
        }
        CancellationMessage message = messageId == null
                ? null
                : new CancellationMessage(
                        new CancellationRequestId(messageId),
                        messages,
                        Objects.requireNonNull(cancellationReasonCode),
                        Objects.requireNonNull(sentAt).toInstant());
        BankCancellationStatus bankStatus =
                answer == null ? null : new BankCancellationStatus(BankCancellationStatus.Code.valueOf(answer), answerReasonCode);
        CancellationState state =
                switch (CancellationStatus.valueOf(Objects.requireNonNull(cancellationStatus))) {
                    case PENDING -> CancellationState.pending(message, bankStatus);
                    case ACCEPTED -> new Accepted(message, bankStatus, Objects.requireNonNull(decidedAt).toInstant());
                    case REJECTED -> new Rejected(message, bankStatus, Objects.requireNonNull(decidedAt).toInstant());
                };
        return new CancellationRequest(
                CancelledBy.valueOf(requestedBy), Objects.requireNonNull(requestedAt).toInstant(), state);
    }
}
