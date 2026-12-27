package com.example.bankproxy.models.payment;

/** Someone with an account at another bank. That bank is a BIC. */
public record Receiver(PersonalData name, String bank, PersonalData accountNumber) {}
