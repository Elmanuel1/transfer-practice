package com.example.bankproxy.clients;

import org.springframework.stereotype.Component;

/** How one bank talks: a translator for each request that it gets. The app of a bank adds these, and nothing else that calls the bank. */
@Component
public record BankTranslator(
        CreditTransferTranslator creditTransfer, StatusRequestTranslator statusRequest, CancellationTranslator cancellation) {}
