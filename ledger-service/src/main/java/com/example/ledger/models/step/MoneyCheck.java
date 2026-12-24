package com.example.ledger.models.step;

import com.example.transfers.models.accountbalance.AccountBalance;
import java.util.List;

/** Whether the sender has the money for a step. */
public sealed interface MoneyCheck {

    /** The new balance of the sender, and of the receiver when that is a customer too. */
    record Enough(List<AccountBalance> newBalances) implements MoneyCheck {}

    record NotEnough() implements MoneyCheck {}
}
