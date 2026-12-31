package com.example.transfers.apis.bankpayment;

import com.example.bankclient.exception.BankProxyFailedException;
import com.example.bankclient.models.returnedpayment.ReturnedPayment;
import com.example.transfers.config.BankPaymentProperties;
import com.example.transfers.config.Job;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.services.bankpayment.BankPaymentService;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;

/** Takes the money that one bank sent back after it had paid, and tells its proxy so. */
@Slf4j
record BankReturnJob(Bank bank, BankPaymentService bankPaymentService, BankPaymentProperties properties) implements Job {

    @Override
    public String name() {
        return "bank-returns-" + bank.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public Duration every() {
        return properties.every();
    }

    /** Two instances at once are safe: a return is saved once. */
    @Override
    public WithoutRedis withoutRedis() {
        return WithoutRedis.RUN;
    }

    @Override
    public void run() {
        try {
            // The proxy lists the oldest ones until they are confirmed. So asking again helps only when one was.
            boolean confirmed = true;
            while (confirmed) {
                confirmed = false;
                for (ReturnedPayment returned : bankPaymentService.findReturns(bank)) {
                    try {
                        confirmed |= bankPaymentService.saveReturn(bank, returned, Instant.now());
                    } catch (BankProxyFailedException failed) {
                        throw failed;
                    } catch (RuntimeException exception) {
                        log.atError().addKeyValue("transfer_id", returned.paymentId()).setCause(exception).log(
                                "The money of transfer {} that came back from the bank {} was not saved, a person has to look",
                                returned.paymentId(),
                                bank);
                    }
                }
            }
        } catch (BankProxyFailedException failed) {
            log.warn("The proxy of the bank {} did not answer about money that came back, the next run asks again", bank, failed);
        }
    }
}
