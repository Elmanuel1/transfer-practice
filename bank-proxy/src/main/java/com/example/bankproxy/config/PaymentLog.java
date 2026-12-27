package com.example.bankproxy.config;

import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentStatus;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.models.payment.SendCount;
import com.example.transfers.config.Metrics;
import io.micrometer.core.instrument.Counter;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.stereotype.Component;

/**
 * What happens to payments, in the log and as counters. Each line carries the id as transfer_id, and never a name or an account
 * number.
 */
@Slf4j
@Component
public class PaymentLog {

    private static final String NOBODY = "nobody";

    private final Metrics metrics;
    private final Counter overdue;
    private final Counter rejectedAnswers;

    PaymentLog(Metrics metrics) {
        this.metrics = metrics;
        overdue = metrics.counter("bank.payments.overdue", "Times that a payment passed a limit without a result");
        rejectedAnswers = metrics.counter(
                "bank.answers.rejected", "What the bank said that does not fit the payment, so it changed nothing");
        // The monitoring can tell zero from missing only when they are all there from the start.
        List.of(PaymentStatus.PAID, PaymentStatus.NOT_PAID).forEach(status -> results(status, NOBODY));
        List.of(CancelledBy.values()).forEach(origin -> results(PaymentStatus.CANCELLED, origin.name()));
        IntStream.rangeClosed(1, SendCount.MOST).forEach(this::sends);
    }

    public LoggingEventBuilder info(PaymentId id) {
        return log.atInfo().addKeyValue("transfer_id", id.value());
    }

    public void send(PaymentId id, int number) {
        sends(number).increment();
        info(id).log("Payment {} goes to the bank, send {}", id, number);
    }

    public void rejectAnswer(PaymentId id, String reason) {
        rejectedAnswers.increment();
        callPerson(id, reason);
    }

    /** What was decided about a payment, before it is saved: its next call says when the last answer came. */
    public void follow(Payment before, Decision decision, Instant now, RetryPolicy policy) {
        PaymentId id = before.order().id();
        if (decision.payment() instanceof Payment.Final result) {
            String origin = result instanceof Payment.Cancelled cancelled ? cancelled.cancelledBy().name() : NOBODY;
            results(result.status(), origin).increment();
            info(id).addKeyValue("cancelled_by", origin).log("Payment {} is {}", id, result.status());
            return;
        }
        if (before instanceof Payment.Open open && open.isOverdue(now, policy)) {
            overdue.increment();
            callPerson(id, "has no result since " + open.openSince());
        }
        if (decision instanceof Decision.CallPerson call) {
            callPerson(id, call.reason());
        }
    }

    private Counter sends(int number) {
        return metrics.counter("bank.sends", "Payments that went to the bank, for the first time or again", "number", Integer.toString(number));
    }

    private Counter results(PaymentStatus status, String cancelledBy) {
        return metrics.counter(
                "bank.payments.results", "Payments with a final result", "status", status.name(), "cancelled_by", cancelledBy);
    }

    private static void callPerson(PaymentId id, String reason) {
        log.atError().addKeyValue("transfer_id", id.value()).log("Payment {} {}", id, reason);
    }
}
