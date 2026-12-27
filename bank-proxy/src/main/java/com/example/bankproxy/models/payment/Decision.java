package com.example.bankproxy.models.payment;

/** What follows from an answer of the bank. */
public sealed interface Decision {

    record End(Payment.Final result) implements Decision {}

    record SendAgain(Payment.InProgress payment) implements Decision {}

    record AskAgain(Payment.Open payment) implements Decision {}

    /** The proxy goes on asking, and a person has to look. */
    record CallPerson(Payment.Open payment, String reason) implements Decision {}
}
