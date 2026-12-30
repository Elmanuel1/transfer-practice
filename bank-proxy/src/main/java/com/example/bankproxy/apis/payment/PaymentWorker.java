package com.example.bankproxy.apis.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.services.payment.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Calls the bank for each payment that is due, in the background, so nobody who gives us a payment waits for the bank. */
@Slf4j
@Component
class PaymentWorker implements DisposableBean {

    private final DueWork<SavedSend> sends;
    private final DueWork<ClaimedPayment<Payment.Open>> questions;
    private final PaymentService payments;
    private final BankProxyProperties properties;

    PaymentWorker(PaymentService payments, BankProxyProperties properties) {
        this.payments = payments;
        this.properties = properties;
        sends = new DueWork<>("sends", properties.openCalls(), payments::saveNextSend, payments::send);
        questions = new DueWork<>("questions", properties.openCalls(), payments::claimNextQuestion, payments::ask);
    }

    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void callBank() {
        send();
        ask();
        // The breaker lets a call through only when somebody wants to make one. So each round tries to send, and this ends once the bank is back.
        try {
            while (payments.stopNextUnsent()) {
                send();
            }
        } catch (RuntimeException failed) {
            log.warn("Could not stop the payments that wait for the bank. It is tried again", failed);
        }
    }

    void send() {
        sends.start();
    }

    void ask() {
        questions.start();
    }

    @Override
    public void destroy() throws InterruptedException {
        sends.takeNoMore();
        questions.takeNoMore();
        // Later than that, another instance takes the payment.
        sends.awaitOpenCalls(properties.claimFor());
        questions.awaitOpenCalls(properties.claimFor());
    }
}
