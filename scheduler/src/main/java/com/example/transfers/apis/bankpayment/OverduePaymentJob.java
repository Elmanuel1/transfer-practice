package com.example.transfers.apis.bankpayment;

import com.example.transfers.config.BankPaymentProperties;
import com.example.transfers.config.Job;
import com.example.transfers.config.Metrics;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.services.bankpayment.BankPaymentService;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Says how long transfers wait for their bank, and calls a person when that is too long. */
@Slf4j
@Component
class OverduePaymentJob implements Job {

    private final BankPaymentService payments;
    private final BankPaymentProperties properties;

    OverduePaymentJob(BankPaymentService payments, BankPaymentProperties properties, Metrics metrics) {
        this.payments = payments;
        this.properties = properties;
        for (BankRequest request : BankRequest.values()) {
            metrics.value(
                    "transfer.requests.overdue",
                    "Requests that wait for longer than their limit, so a person has to look",
                    () -> countOverdue(request),
                    "request",
                    request.name());
            metrics.age(
                    "transfer.requests.oldest.age",
                    "Time that the oldest request waits for its answer",
                    () -> payments.findOldestWaitingSince(request).orElseGet(Instant::now),
                    "request",
                    request.name());
        }
    }

    @Override
    public String name() {
        return "bank-overdue";
    }

    @Override
    public Duration every() {
        return properties.every();
    }

    /** It only reads. */
    @Override
    public WithoutRedis withoutRedis() {
        return WithoutRedis.RUN;
    }

    @Override
    public void run() {
        for (BankRequest request : BankRequest.values()) {
            int overdue = countOverdue(request);
            if (overdue > 0) {
                log.atError().addKeyValue("overdue", overdue).log(
                        "{} transfers wait for {} for longer than its limit, a person has to look", overdue, request);
            }
        }
    }

    private int countOverdue(BankRequest request) {
        Duration limit = request == BankRequest.SEND_TO_BANK ? properties.sendLimit() : properties.resultLimit();
        return payments.countWaiting(request, Instant.now().minus(limit));
    }
}
