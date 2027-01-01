package com.example.bankproxy.models.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * When a bank is asked again.
 *
 * @param maxSends how often a payment is sent at most, always with the same id
 * @param notFoundCountsAfter how long after a send was saved the bank can still say that it does not have the payment, although it does
 * @param statusEvery the time between two status requests for a payment that has no result, and between two repeats of a cancellation
 * request. A "not found" that is older leads to no other send
 * @param overdueAfter how long after the first send a person is told that there is no result
 * @param takesCancellationRequests whether the bank can be asked to cancel a payment
 * @param cancellationStatusEvery the time between two status requests right after a cancellation request
 * @param cancellationStatusFor how long the status requests go out that often
 */
public record RetryPolicy(
        int maxSends,
        Duration notFoundCountsAfter,
        Duration statusEvery,
        List<Duration> overdueAfter,
        boolean takesCancellationRequests,
        Duration cancellationStatusEvery,
        Duration cancellationStatusFor) {

    Instant notFoundCountsFrom(SendCount count) {
        return count.lastAt().plus(notFoundCountsAfter);
    }

    /** After an answer that decided nothing. */
    NextCall after(Instant now, SendCount count, @Nullable CancellationRequest cancellation) {
        Instant notFoundCountsFrom = notFoundCountsFrom(count);
        if (cancellation == null || !cancellation.isOpen()) {
            return NextCall.findStatus(notFoundCountsFrom.isAfter(now) ? notFoundCountsFrom : now.plus(statusEvery));
        }
        NextCall next = after(now, cancellation);
        return notFoundCountsFrom.isAfter(now) && notFoundCountsFrom.isBefore(next.at()) ? NextCall.findStatus(notFoundCountsFrom) : next;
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
        if (count != null && next.at().equals(notFoundCountsFrom(count))) {
            // A repeat goes out up to statusEvery after the answer that led to it.
            return count.sends() == 1 ? count.lastAt() : count.lastAt().minus(statusEvery);
        }
        return next.at().minus(statusEvery);
    }
}
