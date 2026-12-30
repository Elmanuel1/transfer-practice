package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/**
 * What a reply about the status proves. Only {@link #of} makes one, so nothing else can be the reason for a second send or for
 * giving the money back.
 */
public sealed interface StatusCheck {

    final class Paid implements StatusCheck {
        private Paid() {}
    }

    final class Failed implements StatusCheck {
        private final @Nullable String reasonCode;

        private Failed(@Nullable String reasonCode) {
            this.reasonCode = reasonCode;
        }

        @Nullable String reasonCode() {
            return reasonCode;
        }
    }

    final class NotFound implements StatusCheck {
        private NotFound() {}
    }

    /** The bank has it, and does not say yet how it ends. */
    final class AtBank implements StatusCheck {
        private AtBank() {}
    }

    final class Undecided implements StatusCheck {
        private Undecided() {}
    }

    /**
     * Right after a send, "not found" can mean that the bank still works on it, and after a second one, "failed" can be about the
     * first. So both count only when the status request went out late enough. Without a send there is nothing to wait for.
     */
    static StatusCheck of(ClaimedPayment<?> claimed, StatusReply reply, RetryPolicy policy) {
        boolean lateEnough =
                switch (claimed.payment()) {
                    case StoppedPayment _ -> true;
                    case Payment.InProgress payment -> !claimed.claimedAt().isBefore(policy.notFoundCountsFrom(payment.count()));
                };
        boolean sentOnce = claimed.payment() instanceof Payment.InProgress payment && payment.count().sends() == 1;
        return switch (reply) {
            case StatusReply.Paid _ -> new Paid();
            case StatusReply.Failed failed when lateEnough || sentOnce -> new Failed(failed.reasonCode());
            case StatusReply.NotFound _ when lateEnough -> new NotFound();
            case StatusReply.InProgress _ -> new AtBank();
            case StatusReply.Failed _,
                    StatusReply.NotFound _,
                    StatusReply.UnknownCode _,
                    StatusReply.NoAnswer _ -> new Undecided();
        };
    }
}
