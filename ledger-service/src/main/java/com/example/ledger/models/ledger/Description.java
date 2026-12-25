package com.example.ledger.models.ledger;

import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** What a statement says about each side of a transaction. */
@Getter
@RequiredArgsConstructor
public enum Description {
    SENT("Sent", "Received"),
    FEE("Fee", "Fee"),
    RETURNED("Returned", "Returned"),
    FEE_RETURNED("Fee returned", "Fee returned");

    private final String debit;
    private final String credit;

    public static Description ofDebit(String text) {
        return Arrays.stream(values())
                .filter(known -> known.debit.equals(text))
                .findFirst()
                .orElseThrow();
    }
}
