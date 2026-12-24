package com.example.ledger.models.ledger;

import java.util.List;

/** What is held for one transfer: one hold for each currency, or only that of the sender until the rate is known. */
record Holds(List<LedgerTransaction.Hold> all) {

    static Holds among(List<LedgerTransaction> recorded) {
        return new Holds(recorded.stream()
                .filter(LedgerTransaction.Hold.class::isInstance)
                .map(LedgerTransaction.Hold.class::cast)
                .toList());
    }

    /** Whether one of them is for this kind of account. */
    boolean areFor(Class<? extends LedgerAccount> account) {
        return all.stream().anyMatch(hold -> account.isInstance(hold.movement().to()));
    }

    /** Whether these moves pay all that is held, and nothing else from the sender. Only the receiving account is another. */
    boolean arePaidBy(List<LedgerTransaction.Move> moves) {
        return !all.isEmpty()
                && all.stream()
                        .map(LedgerTransaction.Hold::movement)
                        .allMatch(held -> moves.stream()
                                .map(LedgerTransaction.Move::movement)
                                .anyMatch(paid -> held.equals(new Movement(
                                        paid.from(), held.to(), paid.amount(), paid.fee(), paid.currency()))));
    }

    List<LedgerTransaction.Cancel> cancelled() {
        return all.stream().map(LedgerTransaction.Cancel::new).toList();
    }
}
