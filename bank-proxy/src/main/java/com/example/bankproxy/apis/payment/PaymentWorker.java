package com.example.bankproxy.apis.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.services.payment.PaymentService;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Calls the bank for each payment that is due, in the background, so nobody who gives us a payment waits for the bank. */
@Component
class PaymentWorker implements DisposableBean {

    private final DueWork<SavedSend> sends;
    private final DueWork<ClaimedPayment> statusChecks;
    private final BankProxyProperties properties;

    PaymentWorker(PaymentService payments, BankProxyProperties properties) {
        this.properties = properties;
        sends = new DueWork<>("sends", properties.openCalls(), payments::saveNextSend, payments::send);
        statusChecks = new DueWork<>(
                "status checks", properties.openCalls(), payments::claimNextStatusCheck, payments::checkStatus);
    }

    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void callBank() {
        send();
        statusChecks.start();
    }

    void send() {
        sends.start();
    }

    @Override
    public void destroy() throws InterruptedException {
        sends.takeNoMore();
        statusChecks.takeNoMore();
        // Later than that, another instance takes the payment.
        sends.awaitOpenCalls(properties.claimFor());
        statusChecks.awaitOpenCalls(properties.claimFor());
    }
}
