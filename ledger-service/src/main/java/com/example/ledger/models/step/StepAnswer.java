package com.example.ledger.models.step;

/** The final answer for a step. Every repeat gets the same one. */
public sealed interface StepAnswer {

    record Recorded() implements StepAnswer {}

    record Refused(RefusalReason reason) implements StepAnswer {}
}
