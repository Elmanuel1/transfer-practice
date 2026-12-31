package com.example.bankproxy.clients;

import org.springframework.stereotype.Component;

/** Holds a translator for each request that one bank gets. */
@Component
public record BankTranslator(
        CreditTransferTranslator creditTransfer, StatusRequestTranslator statusRequest, CancellationTranslator cancellation) {}
