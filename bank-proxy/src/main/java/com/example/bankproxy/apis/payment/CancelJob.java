package com.example.bankproxy.apis.payment;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.services.payment.PaymentService;
import org.springframework.stereotype.Component;

// The answer cancels nothing yet: CheckJob asks for the status next.
/** Asks the bank to cancel payments. */
@Component
class CancelJob extends PaymentJob<ClaimedPayment<Payment.Open>> {

    CancelJob(PaymentService paymentService, BankProxyProperties properties) {
        super("cancellation requests", paymentService, properties, paymentService::claimNextCancellations, paymentService::cancel);
    }
}
