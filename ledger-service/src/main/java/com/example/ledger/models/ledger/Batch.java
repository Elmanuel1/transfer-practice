package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.exception.UnknownAccountException;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Requests that are saved together. They are added one after the other, and each one sees what those before it did. All of it
 * is in memory: the service saves the result.
 */
public final class Batch {

    // The tables hold 16 digits before the point. One balance above that would fail the whole batch.
    private static final BigDecimal TOO_LARGE = BigDecimal.TEN.pow(16);

    private final Map<AccountBalanceId, AccountBalance> balancesBefore;
    private final Map<AccountBalanceId, AccountBalance> balancesNow;
    private final Map<String, List<LedgerTransaction>> transactionsOfTransfer;
    private final Map<String, RefusalReason> refusalOfTransfer;

    private final Set<AccountBalanceId> changedCustomers = new LinkedHashSet<>();
    private final Set<AccountBalanceId> customersWithTooLittle = new LinkedHashSet<>();
    private final List<LedgerTransaction> newTransactions = new ArrayList<>();
    private final List<RefusedTransaction> newRefusals = new ArrayList<>();
    private final List<LedgerAnswer> answers = new ArrayList<>();

    /** Needs what is recorded for all transfers of the batch, and the balances of all their customers. */
    public Batch(LedgerRecords recorded, List<AccountBalance> balances) {
        balancesBefore = balances.stream().collect(Collectors.toMap(AccountBalance::id, Function.identity()));
        balancesNow = new HashMap<>(balancesBefore);
        transactionsOfTransfer = recorded.transactions().stream()
                .collect(Collectors.groupingBy(
                        LedgerTransaction::transferId, HashMap::new, Collectors.toCollection(ArrayList::new)));
        refusalOfTransfer = new HashMap<>(recorded.refusals());
    }

    /** Works out the answer to the request and what it changes. A wrong request changes nothing for the others. */
    public void add(LedgerRequest request) {
        String transferId = request.transferId();
        List<LedgerTransaction> transactionsSoFar =
                transactionsOfTransfer.computeIfAbsent(transferId, id -> new ArrayList<>());
        try {
            LedgerTransactions wanted = Bookkeeping.transactionsOf(request, transactionsSoFar);
            if (wanted.areAmong(transactionsSoFar)) {
                answers.add(new LedgerAnswer.Recorded());
                return;
            }
            Bookkeeping.requireInOrder(request, transactionsSoFar);
            RefusalReason earlierRefusal = refusalOfTransfer.get(transferId);
            if (earlierRefusal != null) {
                answers.add(new LedgerAnswer.Refused(earlierRefusal));
                return;
            }

            Set<AccountBalanceId> customers = new HashSet<>(request.customers());
            transactionsSoFar.forEach(transaction -> customers.addAll(transaction.customers()));
            Set<AccountBalanceId> unknown = new HashSet<>(customers);
            unknown.removeAll(balancesNow.keySet());
            if (!unknown.isEmpty()) {
                throw new UnknownAccountException(unknown);
            }

            List<AccountBalance> balancesAfter =
                    balancesNowOf(customers).stream().map(wanted::applyTo).toList();
            List<AccountBalanceId> tooLittle = balancesAfter.stream()
                    .filter(AccountBalance::isOverdrawn)
                    .map(AccountBalance::id)
                    .toList();
            if (!tooLittle.isEmpty()) {
                RefusalReason reason = RefusalReason.INSUFFICIENT_FUNDS;
                customersWithTooLittle.addAll(tooLittle);
                refusalOfTransfer.put(transferId, reason);
                wanted.all().forEach(transaction -> newRefusals.add(new RefusedTransaction(transaction, reason)));
                answers.add(new LedgerAnswer.Refused(reason));
                return;
            }
            for (AccountBalance balance : balancesAfter) {
                if (balance.posted().compareTo(TOO_LARGE) >= 0) {
                    throw new InvalidLedgerRequestException(
                            Field.AMOUNT, balance.posted().toPlainString());
                }
            }

            balancesAfter.forEach(balance -> balancesNow.put(balance.id(), balance));
            changedCustomers.addAll(customers);
            transactionsSoFar.addAll(wanted.all());
            newTransactions.addAll(wanted.all());
            answers.add(new LedgerAnswer.Recorded());
        } catch (WrongRequestException wrong) {
            answers.add(new LedgerAnswer.Wrong(wrong));
        }
    }

    /** One for each request, in the same order. */
    public List<LedgerAnswer> answers() {
        return List.copyOf(answers);
    }

    public List<BalanceChange> balanceChanges() {
        return balancesNowOf(changedCustomers).stream()
                .map(now -> new BalanceChange(Objects.requireNonNull(balancesBefore.get(now.id())), now))
                .toList();
    }

    public List<LedgerTransaction> newTransactions() {
        return List.copyOf(newTransactions);
    }

    public List<RefusedTransaction> newRefusals() {
        return List.copyOf(newRefusals);
    }

    /** The balances that a payment was refused for. */
    public List<AccountBalance> balancesWithTooLittle() {
        return balancesNowOf(customersWithTooLittle);
    }

    /** All that the ledger must have for these transfers once the batch is saved. */
    public LedgerRecords allRecords() {
        return new LedgerRecords(
                transactionsOfTransfer.values().stream().flatMap(List::stream).collect(Collectors.toSet()), refusalOfTransfer);
    }

    /** Nothing to save, and an answer that stands for something saved before. */
    public boolean onlyRepeats() {
        return newTransactions.isEmpty()
                && newRefusals.isEmpty()
                && answers.stream().anyMatch(answer -> !(answer instanceof LedgerAnswer.Wrong));
    }

    private List<AccountBalance> balancesNowOf(Set<AccountBalanceId> ids) {
        return ids.stream().map(id -> Objects.requireNonNull(balancesNow.get(id))).toList();
    }
}
