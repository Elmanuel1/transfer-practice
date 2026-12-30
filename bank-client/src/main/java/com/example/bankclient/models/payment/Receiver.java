package com.example.bankclient.models.payment;

/** The bank is a BIC, and the account number an IBAN or a local number. */
public record Receiver(String name, String bank, String accountNumber) {

    /** So no log line can show who it is. */
    @Override
    public String toString() {
        return "Receiver[***]";
    }
}
