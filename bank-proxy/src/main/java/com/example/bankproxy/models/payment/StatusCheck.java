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

    final class Undecided implements StatusCheck {
        private Undecided() {}
    }

    /**
     * Right after a send, "not found" can mean that the bank still works on it. After a second send, "failed" can be about the
     * first one. So both count only when the question was asked late enough.
     */
    static StatusCheck of(ClaimedPayment asked, StatusReply reply, RetryPolicy policy) {
        SendCount count = asked.payment().count();
        boolean lateEnough = !asked.claimedAt().isBefore(policy.trustedFrom(count));
        return switch (reply) {
            case StatusReply.Paid _ -> new Paid();
            case StatusReply.Failed failed when lateEnough || count.sends() == 1 -> new Failed(failed.reasonCode());
            case StatusReply.NotFound _ when lateEnough -> new NotFound();
            case StatusReply.Failed _,
                    StatusReply.NotFound _,
                    StatusReply.InProgress _,
                    StatusReply.UnknownCode _,
                    StatusReply.NoAnswer _ -> new Undecided();
        };
    }
}
