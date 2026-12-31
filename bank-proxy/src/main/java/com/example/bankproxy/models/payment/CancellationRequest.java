package com.example.bankproxy.models.payment;

import com.example.bankproxy.models.payment.CancellationState.Accepted;
import com.example.bankproxy.models.payment.CancellationState.NeverArrived;
import com.example.bankproxy.models.payment.CancellationState.Rejected;
import com.example.bankproxy.models.payment.CancellationState.Sent;
import com.example.bankproxy.models.payment.CancellationState.Undecided;
import com.example.bankproxy.models.payment.CancellationState.Unsent;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The wish to cancel a payment. There is one for each payment, whoever asks and however often. */
public record CancellationRequest(CancelledBy requestedBy, Instant requestedAt, CancellationState state) {

    static CancellationRequest unsent(CancelledBy requestedBy, Instant now) {
        return new CancellationRequest(requestedBy, now, new Unsent());
    }

    /** A bank that takes no requests refuses each one. */
    static CancellationRequest toBank(CancelledBy requestedBy, Instant now, RetryPolicy policy) {
        return new CancellationRequest(requestedBy, now, firstState(requestedBy, now, policy));
    }

    CancellationRequest toBank(Instant now, RetryPolicy policy) {
        return new CancellationRequest(requestedBy, requestedAt, firstState(requestedBy, now, policy));
    }

    /** Only a customer changes where a request came from, because the customer has to see how it ends. */
    CancellationRequest byCustomer() {
        return new CancellationRequest(CancelledBy.CUSTOMER, requestedAt, state);
    }

    boolean isOpen() {
        return !(state instanceof Rejected);
    }

    /** The bank cancelled the payment, or never had it. */
    boolean endsWhenNotFound() {
        return state instanceof Accepted || state instanceof NeverArrived;
    }

    /** The bank accepted. That answer can get lost, and then the payment failed for the reason that the request had. */
    boolean endsWhenFailed(@Nullable String reasonCode) {
        CancellationMessage message = state.message();
        return state instanceof Accepted
                || (isOpen() && message != null && message.reasonCode().equals(reasonCode));
    }

    boolean neverArrived() {
        return state instanceof NeverArrived;
    }

    /** The bank has the payment after all, so it gets one new message. */
    CancellationRequest arrived(Instant now) {
        return state instanceof NeverArrived(CancellationMessage message, var _) ? with(new Sent(message.second(now))) : this;
    }

    /** The last message that went out, or the request when there is none. */
    Instant lastSentAt() {
        CancellationMessage message = state.message();
        return message == null ? requestedAt : message.sentAt();
    }

    CancellationRequest accept(Instant now) {
        return state instanceof Accepted ? this : with(new Accepted(state.message(), state.bankStatus(), now));
    }

    CancellationRequest reject(Instant now) {
        return state instanceof Rejected ? this : with(new Rejected(state.message(), state.bankStatus(), now));
    }

    /** The first answer counts, except that "not decided yet" can be followed by a decision. */
    CancellationRequest withBankStatus(BankCancellationStatus bankStatus, Instant now) {
        return switch (state) {
            case Sent(CancellationMessage message) -> with(decided(message, bankStatus, now));
            case Undecided(CancellationMessage message, var _) -> with(decided(message, bankStatus, now));
            case Unsent _, NeverArrived _, Accepted _, Rejected _ -> this;
        };
    }

    /** "Not decided yet" can come late, and contradicts nothing. There is a second message only when the first was never had. */
    boolean contradicts(CancellationMessage message, BankCancellationStatus bankStatus) {
        BankCancellationStatus first = message.equals(state.message()) ? state.bankStatus() : BankCancellationStatus.NEVER_HAD_IT;
        return first != null
                && first.code() != BankCancellationStatus.Code.PDCR
                && bankStatus.code() != BankCancellationStatus.Code.PDCR
                && (first.code() != bankStatus.code() || first.neverHadThePayment() != bankStatus.neverHadThePayment());
    }

    CancellationRequest with(CancellationState next) {
        return new CancellationRequest(requestedBy, requestedAt, next);
    }

    private static CancellationState firstState(CancelledBy requestedBy, Instant now, RetryPolicy policy) {
        return policy.takesCancellationRequests()
                ? new Sent(CancellationMessage.first(requestedBy, now))
                : new Rejected(null, null, now);
    }

    // After a second message, the bank had the payment. So a second "never had it" is a refusal like any other.
    private static CancellationState decided(CancellationMessage message, BankCancellationStatus bankStatus, Instant now) {
        return switch (bankStatus.code()) {
            case CNCL -> new Accepted(message, bankStatus, now);
            case PDCR -> new Undecided(message, bankStatus);
            case RJCR ->
                bankStatus.neverHadThePayment() && message.number() == 1
                        ? new NeverArrived(message, bankStatus)
                        : new Rejected(message, bankStatus, now);
        };
    }
}
