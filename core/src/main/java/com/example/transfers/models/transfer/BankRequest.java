package com.example.transfers.models.transfer;

import java.util.Arrays;

/** What a transfer waits for once the ledger took the money and a bank has to pay it. */
public enum BankRequest {
    /** The proxy of the bank does not say yet that it sent the payment. */
    SEND_TO_BANK,
    /** The bank has to say what became of it. */
    RESULT;

    public static boolean has(String name) {
        return Arrays.stream(values()).anyMatch(request -> request.name().equals(name));
    }
}
