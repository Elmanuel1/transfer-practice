package com.example.transfers.apis.bankpayment;

import com.example.transfers.config.BankPaymentProperties;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.services.bankpayment.BankPaymentService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Each bank has jobs of its own, so a proxy that is slow or down does not hold up the other one. */
@Configuration
class BankJobConfig {

    @Bean
    BankResultJob partnerResultJob(BankPaymentService payments, BankPaymentProperties properties) {
        return new BankResultJob(Bank.PARTNER, payments, properties);
    }

    @Bean
    BankResultJob northResultJob(BankPaymentService payments, BankPaymentProperties properties) {
        return new BankResultJob(Bank.NORTH, payments, properties);
    }

    @Bean
    BankReturnJob partnerReturnJob(BankPaymentService payments, BankPaymentProperties properties) {
        return new BankReturnJob(Bank.PARTNER, payments, properties);
    }

    @Bean
    BankReturnJob northReturnJob(BankPaymentService payments, BankPaymentProperties properties) {
        return new BankReturnJob(Bank.NORTH, payments, properties);
    }
}
