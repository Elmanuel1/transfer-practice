package com.example.ledger.models.ledger;

/** Someone's account at a bank, as the sender gave it. */
public record OutsideAccount(String name, String bank, String accountNumber) {

    /** Personal details must not reach a log. */
    @Override
    public String toString() {
        return "OutsideAccount[not shown]";
    }
}
