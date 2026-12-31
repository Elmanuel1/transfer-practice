package com.example.transfers.apis.bankpayment;

import com.example.transfers.config.RequestHandler;
import com.example.transfers.services.bankpayment.BankPaymentService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Hears from the proxy of one bank that a payment changed, asks for it, and saves what the proxy answers. */
record BankPaymentHandler(BankPaymentService bankPaymentService, String topic, List<Duration> delays) implements RequestHandler {

    /** The proxy has the payment and did not send it yet, which the transfer knows. */
    private static final String PENDING = "PENDING";

    @Override
    public Set<String> requests() {
        return Set.of("IN_PROGRESS", "PAID", "NOT_PAID", "FAILED", "CANCELLED");
    }

    @Override
    public void handle(String paymentId, String status) {
        if (!status.equals(PENDING)) {
            bankPaymentService.saveResult(paymentId, Instant.now());
        }
    }
}
