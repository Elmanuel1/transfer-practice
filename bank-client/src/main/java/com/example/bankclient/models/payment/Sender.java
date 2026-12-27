package com.example.bankclient.models.payment;

/** Our customer. A bank needs the name and the address to check a payment for fraud and sanctions. */
public record Sender(String accountId, String name, String street, String postcode, String town, String country) {}
