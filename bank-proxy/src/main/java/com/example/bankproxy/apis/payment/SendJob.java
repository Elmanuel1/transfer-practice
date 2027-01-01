package com.example.bankproxy.apis.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.services.payment.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends payments to the bank, for the first time or again. {@link CheckJob} has each of them next. */
@Slf4j
@Component
class SendJob extends PaymentJob<SavedSend> {

    private final PaymentService paymentService;

    SendJob(PaymentService paymentService, BankProxyProperties properties) {
        super("sends", paymentService, properties, paymentService::saveNextSends, paymentService::send);
        this.paymentService = paymentService;
    }

    /** Gives the payments that waited too long for their send to {@link CheckJob}. */
    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void giveUpLateSends() {
        try {
            paymentService.checkLateRepeats();
            // The breaker lets a call through only when somebody wants to make one. So each round tries to send, and this ends once the bank is back.
            while (paymentService.stopNextUnsent()) {
                start();
            }
        } catch (RuntimeException failed) {
            log.warn("Could not give up the sends that waited too long. It is tried again", failed);
        }
    }
}
