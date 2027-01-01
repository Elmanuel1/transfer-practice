package com.example.bankproxy.apis.payment;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.services.payment.PaymentService;
import org.springframework.stereotype.Component;

// A payment that the bank does not have goes to SendJob, and after its last send to CancelJob.
/** Asks the bank for the status of payments. */
@Component
class CheckJob extends PaymentJob<ClaimedPayment<Payment.Open>> {

    CheckJob(PaymentService paymentService, BankProxyProperties properties) {
        super("status checks", paymentService, properties, paymentService::claimNextChecks, paymentService::check);
    }
}
