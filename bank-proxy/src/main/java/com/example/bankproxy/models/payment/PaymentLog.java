package com.example.bankproxy.models.payment;

import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.spi.LoggingEventBuilder;

/** The log lines about a payment. Each carries its id as transfer_id, and never a name or an account number. */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PaymentLog {

    public static LoggingEventBuilder info(PaymentId id) {
        return log.atInfo().addKeyValue("transfer_id", id.value());
    }

    public static void callPerson(PaymentId id, String reason) {
        log.atError().addKeyValue("transfer_id", id.value()).log("Payment {} {}", id, reason);
    }

    /** Before its next call is replaced, because that call says when the last answer came. */
    public static void callPersonWhenOverdue(Payment payment, Instant now, RetryPolicy policy) {
        if (payment instanceof Payment.Open open && open.isOverdue(now, policy)) {
            callPerson(open.order().id(), "has no result since " + open.openSince());
        }
    }
}
