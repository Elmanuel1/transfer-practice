package com.example.transfers.models.account;

/** Who owns an account. A bank needs it to check a payment for fraud and sanctions. The country is an ISO 3166 code. */
public record Holder(String name, String street, String postcode, String town, String country) {}
