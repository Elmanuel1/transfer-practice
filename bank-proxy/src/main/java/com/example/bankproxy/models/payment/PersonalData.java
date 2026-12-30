package com.example.bankproxy.models.payment;

/** Something about a person that must not reach a log, such as a name or an account number. */
public record PersonalData(String value) {

    @Override
    public String toString() {
        return "***";
    }
}
