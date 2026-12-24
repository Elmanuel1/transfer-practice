package com.example.ledger.models.ledger;

/** One payment, by the id that its product gave it. */
public record ClientId(Product product, String id) {}
