package com.example.bankproxy.models.payment;

/** What follows from an answer of the bank. */
public sealed interface Decision {

    /** As it is from now on. */
    Payment payment();

    record End(Payment.Final payment) implements Decision {}

    record SendAgain(Payment.InProgress payment) implements Decision {}

    record AskAgain(Payment.Open payment) implements Decision {}

    /** The proxy goes on asking, and a person has to look. */
    record CallPerson(Payment.InProgress payment, String reason) implements Decision {}
}
