package com.example.bankproxy.models.payment;

/** What follows from an answer of the bank. */
public sealed interface Decision {

    record End(Payment.Final result) implements Decision {}

    record SendAgain(Payment.InProgress payment) implements Decision {}

    record AskAgain(Payment.InProgress payment) implements Decision {}
}
