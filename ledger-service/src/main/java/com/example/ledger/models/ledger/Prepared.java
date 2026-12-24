package com.example.ledger.models.ledger;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.models.accountbalance.AccountBalance;
import java.util.List;

/**
 * A group that is worked out. It is true only if nothing else changes the ledger until it is saved.
 *
 * @param refusedBalances what the senders that had too little must have at the end
 * @param after what the ledger must have for these transfers at the end
 * @param answers one for each request, in the same order
 */
public record Prepared(
        List<BalanceChange> changes,
        List<LedgerTransaction> transactions,
        List<RefusedTransaction> refusals,
        List<AccountBalance> refusedBalances,
        LedgerRecords after,
        List<LedgerAnswer> answers) {

    /** Nothing to save, and an answer that stands for something saved before. */
    public boolean onlyRepeats() {
        return transactions.isEmpty()
                && refusals.isEmpty()
                && answers.stream().anyMatch(answer -> !(answer instanceof LedgerAnswer.Wrong));
    }
}
