package com.example.transfers.apis.bankpayment;

import com.example.bankclient.exception.BankProxyFailedException;
import com.example.bankclient.models.payment.PaymentAnswer;
import com.example.transfers.config.BankPaymentProperties;
import com.example.transfers.config.Job;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.transfer.WaitingForBank;
import com.example.transfers.services.bankpayment.BankPaymentService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;

/** Asks the proxy of one bank what became of the payments that wait for long, in case its message got lost. */
@Slf4j
record BankResultJob(Bank bank, BankPaymentService bankPaymentService, BankPaymentProperties properties) implements Job {

    @Override
    public String name() {
        return "bank-results-" + bank.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public Duration every() {
        return properties.every();
    }

    /** Two instances at once are safe: the proxy does each request once, and each answer is saved once. */
    @Override
    public WithoutRedis withoutRedis() {
        return WithoutRedis.RUN;
    }

    @Override
    public void run() {
        Instant since = Instant.now().minus(properties.after());
        try {
            List<WaitingForBank> page = bankPaymentService.findWaiting(bank, since, "", properties.size());
            while (!page.isEmpty()) {
                Map<String, PaymentAnswer> answers = bankPaymentService.ask(bank, page, Instant.now().minus(properties.sendLimit()));
                for (WaitingForBank asked : page) {
                    try {
                        bankPaymentService.saveAnswer(asked, Objects.requireNonNull(answers.get(asked.id())), Instant.now());
                    } catch (RuntimeException exception) {
                        log.atError().addKeyValue("transfer_id", asked.id()).setCause(exception).log(
                                "The answer of the bank {} for transfer {} was not saved, the next run asks again", bank, asked.id());
                    }
                }
                page = bankPaymentService.findWaiting(bank, since, page.getLast().id(), properties.size());
            }
        } catch (BankProxyFailedException failed) {
            log.warn("The proxy of the bank {} did not say what became of its payments, the next run asks again", bank, failed);
        }
    }
}
