package com.example.testbank

import com.example.bankproxy.clients.BankMessageTranslator
import com.example.bankproxy.clients.BankSignatureVerifier
import com.example.bankproxy.clients.CancellationTranslator
import com.example.bankproxy.clients.CreditTransferTranslator
import com.example.bankproxy.clients.StatusRequestTranslator
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** For the tests that call no bank. */
@Configuration
class SilentTranslator {

    @Bean
    CreditTransferTranslator creditTransfer() {
        {} as CreditTransferTranslator
    }

    @Bean
    StatusRequestTranslator statusRequest() {
        {} as StatusRequestTranslator
    }

    @Bean
    CancellationTranslator cancellation() {
        {} as CancellationTranslator
    }

    @Bean
    BankMessageTranslator message() {
        {} as BankMessageTranslator
    }

    @Bean
    BankSignatureVerifier signature() {
        {} as BankSignatureVerifier
    }
}
