package com.example.transfers.models.user;

/** Who owns one or more accounts. A bank needs it to check a payment for fraud and sanctions. The country is an ISO 3166 code. */
public record User(String id, String name, String street, String postcode, String town, String country) {}
