package com.example.bankproxy.apis.payment;

import com.example.bankproxy.services.payment.PaymentService;
import com.example.transfers.config.Metrics;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Reports how long the oldest payment has waited for its result. While the bank is down, only this and the breaker show it. */
@Component
class OldestPaymentAge {

    OldestPaymentAge(PaymentService paymentService, Metrics metrics) {
        metrics.age(
                "bank.payments.oldest.age",
                "Time that the oldest payment has no result",
                () -> paymentService.findOldestOpen().orElseGet(Instant::now));
    }
}
