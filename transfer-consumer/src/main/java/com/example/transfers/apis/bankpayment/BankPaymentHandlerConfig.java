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
    BankPaymentHandler partnerPaymentHandler(BankPaymentService bankPaymentService, ConsumerProperties properties) {
        return handlerOf(Bank.PARTNER, bankPaymentService, properties);
    }

    @Bean
    BankPaymentHandler northPaymentHandler(BankPaymentService bankPaymentService, ConsumerProperties properties) {
        return handlerOf(Bank.NORTH, bankPaymentService, properties);
    }

    private static BankPaymentHandler handlerOf(Bank bank, BankPaymentService bankPaymentService, ConsumerProperties properties) {
        return new BankPaymentHandler(
                bankPaymentService, Objects.requireNonNull(properties.paymentTopics().get(bank)), properties.retryDelays());
    }
}
