package com.example.bankproxy.models.payment;

/** Our customer. A bank needs the name and the address to check a payment. The country is an ISO 3166 code. */
public record Sender(
        String accountId, PersonalData name, PersonalData street, PersonalData postcode, PersonalData town, String country) {}
