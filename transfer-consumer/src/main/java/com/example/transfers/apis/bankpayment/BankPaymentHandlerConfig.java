package com.example.transfers.apis.bankpayment;

import com.example.transfers.config.ConsumerProperties;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.services.bankpayment.BankPaymentService;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Each proxy has a database and so a topic of its own, and each topic has its own handler. */
@Configuration
class BankPaymentHandlerConfig {

    @Bean
    BankPaymentHandler partnerPaymentHandler(BankPaymentService payments, ConsumerProperties properties) {
        return handlerOf(Bank.PARTNER, payments, properties);
    }

    @Bean
    BankPaymentHandler northPaymentHandler(BankPaymentService payments, ConsumerProperties properties) {
        return handlerOf(Bank.NORTH, payments, properties);
    }

    private static BankPaymentHandler handlerOf(Bank bank, BankPaymentService payments, ConsumerProperties properties) {
        return new BankPaymentHandler(
                payments, Objects.requireNonNull(properties.paymentTopics().get(bank)), properties.retryDelays());
    }
}
