package com.example.bankproxy.models.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * When a bank is asked again.
 *
 * @param maxSends how often a payment is sent at most, always with the same id
 * @param trustedAfter how long after a send was saved the bank can still say that it does not have the payment, although it does
 * @param statusEvery the time between two questions about a payment that has no result, and between two repeats of a cancellation
 * request
 * @param overdueAfter how long after the first send a person is told that there is no result
 * @param takesCancellationRequests whether the bank can be asked to cancel a payment
 * @param cancellationStatusEvery the time between two questions right after a cancellation request
 * @param cancellationStatusFor how long the questions come that often
 */
public record RetryPolicy(
        int maxSends,
        Duration trustedAfter,
        Duration statusEvery,
        List<Duration> overdueAfter,
        boolean takesCancellationRequests,
        Duration cancellationStatusEvery,
        Duration cancellationStatusFor) {

    Instant trustedFrom(SendCount count) {
        return count.lastAt().plus(trustedAfter);
    }

    /** After an answer that decided nothing. */
    NextCall after(Instant now, SendCount count, @Nullable CancellationRequest cancellation) {
        Instant trustedFrom = trustedFrom(count);
        if (cancellation == null || !cancellation.isOpen()) {
            return NextCall.findStatus(trustedFrom.isAfter(now) ? trustedFrom : now.plus(statusEvery));
        }
        NextCall next = after(now, cancellation);
        return trustedFrom.isAfter(now) && trustedFrom.isBefore(next.at()) ? NextCall.findStatus(trustedFrom) : next;
    }

    NextCall after(Instant now, CancellationRequest cancellation) {
        Instant sentAt = cancellation.lastSentAt();
        if (now.isBefore(sentAt.plus(cancellationStatusFor))) {
            return NextCall.findStatus(now.plus(cancellationStatusEvery));
        }
        if (!(cancellation.state() instanceof CancellationState.Sent)) {
            return NextCall.findStatus(now.plus(statusEvery));
        }
        Instant firstRepeat = sentAt.plus(statusEvery);
        return NextCall.requestCancellation(firstRepeat.isAfter(now) ? firstRepeat : now.plus(statusEvery));
    }

    /** True for the first question that counts after the last send, or right after the bank refused a cancellation. */
    boolean isFirstTrusted(NextCall asked, SendCount count, @Nullable CancellationRequest cancellation) {
        boolean justRefused = cancellation != null
                && cancellation.state() instanceof CancellationState.Rejected(var _, var _, Instant decidedAt)
                && asked.at().equals(decidedAt);
        return justRefused || asked.at().equals(trustedFrom(count));
    }

    /** True when a person has to be told since the answer before the call that was due next. */
    boolean isOverdue(Instant now, Instant startedAt, Instant lastAnswer) {
        return overdueAfter.stream().map(startedAt::plus).anyMatch(limit -> limit.isAfter(lastAnswer) && !limit.isAfter(now));
    }

    /**
     * When the answer came that led to the next call. That call is a fixed time after it, so no time is lost. It can be a little
     * too early, and then a person is told twice.
     */
    Instant lastAnswer(NextCall next, @Nullable SendCount count, @Nullable CancellationRequest cancellation) {
        if (cancellation != null
                && cancellation.isOpen()
                && !next.at().isAfter(cancellation.lastSentAt().plus(cancellationStatusFor).plus(cancellationStatusEvery))) {
            return next.at().minus(cancellationStatusEvery);
        }
        if (count != null && next.at().equals(trustedFrom(count))) {
            return count.lastAt();
        }
        return next.at().minus(statusEvery);
    }
}
