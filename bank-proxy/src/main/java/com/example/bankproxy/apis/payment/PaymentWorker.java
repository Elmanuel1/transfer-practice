package com.example.bankproxy.apis.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.CompletedRequest;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.services.payment.PaymentService;
import com.example.transfers.database.GroupCommit;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Calls the bank for each payment that is due, in the background, so nobody who gives us a payment waits for the bank. */
@Slf4j
@Component
class PaymentWorker implements DisposableBean {

    private final DueWork<SavedSend> creditTransfers;
    private final DueWork<ClaimedPayment<Payment.Open>> followUpRequests;
    private final PaymentService payments;
    private final BankProxyProperties properties;
    private final GroupCommit<CompletedRequest, Optional<SavedSend>> replies;

    PaymentWorker(PaymentService payments, BankProxyProperties properties) {
        this.payments = payments;
        this.properties = properties;
        replies = new GroupCommit<>(properties.batchSize(), payments::saveReplies);
        creditTransfers = new DueWork<>("credit transfers", properties.openCalls(), properties.batchSize(), payments::saveNextSends, send -> save(payments.send(send)));
        followUpRequests = new DueWork<>("follow-up requests", properties.openCalls(), properties.batchSize(), payments::claimNextFollowUpRequests, claimed -> save(payments.sendFollowUpRequest(claimed)));
    }

    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void callBank() {
        startCreditTransfers();
        startFollowUpRequests();
        // The breaker lets a call through only when somebody wants to make one. So each round tries to send, and this ends once the bank is back.
        try {
            while (payments.stopNextUnsent()) {
                startCreditTransfers();
            }
        } catch (RuntimeException failed) {
            log.warn("Could not stop the payments that wait for the bank. It is tried again", failed);
        }
    }

    private void save(CompletedRequest completed) {
        replies.save(completed).ifPresent(again -> replies.save(payments.send(again)));
    }

    void startCreditTransfers() {
        creditTransfers.start();
    }

    void startFollowUpRequests() {
        followUpRequests.start();
    }

    @Override
    public void destroy() throws InterruptedException {
        creditTransfers.shutdown();
        followUpRequests.shutdown();
        // Later than that, another instance takes the payment.
        creditTransfers.awaitTermination(properties.claimFor());
        followUpRequests.awaitTermination(properties.claimFor());
    }
}
