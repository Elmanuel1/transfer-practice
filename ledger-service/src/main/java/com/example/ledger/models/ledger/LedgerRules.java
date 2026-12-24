package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.exception.UnknownAccountException;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** The rules that need what the ledger has stored. What a request alone can show is checked where it arrives. */
public final class LedgerRules {

    private LedgerRules() {}

    /** Every account is a customer with a balance in that currency, or one of our own. */
    public static void requireKnownAccounts(
            LedgerRequest request, List<AccountBalance> customers, Set<AccountBalanceId> ourOwn) {
        Set<AccountBalanceId> unknown = new HashSet<>(request.accounts());
        customers.stream().map(AccountBalance::id).forEach(unknown::remove);
        unknown.removeAll(ourOwn);
        if (!unknown.isEmpty()) {
            throw new UnknownAccountException(unknown);
        }
    }

    /** A balance knows only the sum of all holds, so without this one transfer could spend what another one holds. */
    public static void requireOnlyItsOwnHolds(
            LedgerRequest request, List<AccountBalance> customers, List<LedgerTransaction> stored) {
        List<LedgerTransaction> parents = Stream.concat(request.transactions().stream(), stored.stream()).toList();
        for (LedgerTransaction transaction : request.transactions()) {
            String parentId = transaction.parentLedgerTransactionId();
            if (parentId != null
                    && parents.stream().noneMatch(parent -> parent.id().equals(parentId) && transaction.matches(parent))) {
                throw new InvalidLedgerRequestException(Field.PARENT_LEDGER_TRANSACTION_ID, parentId);
            }
            if (transaction.kind() == LedgerTransactionKind.HOLD
                    && customers.stream().anyMatch(customer -> transaction.amountFor(customer.id()).signum() > 0)) {
                throw new InvalidLedgerRequestException(Field.AMOUNT, transaction.id());
            }
        }
    }

    /** A refusal is for good, so a wrong amount next to the end of a hold must not refuse both. */
    public static void requireHoldCanEnd(LedgerRequest request, List<AccountBalance> newBalances) {
        if (!request.parentIds().isEmpty() && newBalances.stream().anyMatch(AccountBalance::isOverdrawn)) {
            throw new InvalidLedgerRequestException(Field.AMOUNT, request.transferId());
        }
    }
}
