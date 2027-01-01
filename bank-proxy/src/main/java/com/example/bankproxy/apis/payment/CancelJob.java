package com.example.bankproxy.apis.payment;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.services.payment.PaymentService;
import org.springframework.stereotype.Component;

/** Asks the bank to cancel payments. The answer cancels nothing yet: {@link CheckJob} asks for the status next. */
@Component
class CancelJob extends PaymentJob<ClaimedPayment<Payment.Open>> {

    CancelJob(PaymentService paymentService, BankProxyProperties properties) {
        super("cancellation requests", paymentService, properties, paymentService::claimNextCancellations, paymentService::cancel);
    }
}
