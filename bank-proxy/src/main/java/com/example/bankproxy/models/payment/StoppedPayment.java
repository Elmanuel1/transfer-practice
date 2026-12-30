package com.example.bankproxy.models.payment;

import java.time.Instant;

/**
 * It was never sent, and never will be. The money goes back only when the bank says that it does not have it. That counts at
 * once, because no send can still arrive.
 */
public record StoppedPayment(PaymentOrder order, CancellationRequest cancellation, NextCall nextCall) implements Payment.Open {

    @Override
    public PaymentStatus status() {
        return PaymentStatus.PENDING;
    }

    @Override
    public Decision decide(StatusCheck check, Instant now, RetryPolicy policy) {
        return switch (check) {
            case StatusCheck.NotFound _ ->
                new Decision.End(new Payment.Cancelled(order, cancellation.requestedBy(), cancellation.accept(now)));
            case StatusCheck.Undecided _ ->
                new Decision.AskAgain(new StoppedPayment(order, cancellation, policy.after(now, cancellation)));
            case StatusCheck.Paid _, StatusCheck.Failed _, StatusCheck.AtBank _ -> atBank(now, policy);
        };
    }

    /** With the highest number of sends, it is never sent. Only a customer's request goes on to the bank. */
    public Decision.CallPerson atBank(Instant now, RetryPolicy policy) {
        SendCount last = new SendCount(SendCount.MOST, now, now);
        Payment.InProgress found = cancellation.requestedBy() == CancelledBy.CUSTOMER
                ? Payment.InProgress.withRequest(order, last, cancellation.toBank(now, policy), now)
                : new Payment.InProgress(order, last, null, NextCall.findStatus(now));
        return new Decision.CallPerson(found, "is at the bank, and was never sent");
    }

    @Override
    public Instant openSince() {
        return cancellation.requestedAt();
    }

    @Override
    public boolean isOverdue(Instant now, RetryPolicy policy) {
        return policy.isOverdue(now, openSince(), policy.lastAnswer(nextCall, null, cancellation));
    }

    @Override
    public StoppedPayment requestCancellation(CancelledBy requestedBy, Instant now, RetryPolicy policy) {
        return requestedBy == CancelledBy.CUSTOMER ? new StoppedPayment(order, cancellation.byCustomer(), nextCall) : this;
    }
}
