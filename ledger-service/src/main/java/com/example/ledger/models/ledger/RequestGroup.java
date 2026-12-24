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

/** Works out requests in memory, one after the other. Each one sees what those before it did. */
public final class RequestGroup {

    // The tables hold 16 digits before the point. One balance above that would fail the whole group.
    private static final BigDecimal TOO_LARGE = BigDecimal.TEN.pow(16);

    private final Map<AccountBalanceId, AccountBalance> balancesBefore;
    private final Map<AccountBalanceId, AccountBalance> balances;
    private final Map<String, List<LedgerTransaction>> recorded;
    private final Map<String, RefusalReason> refused;

    private final Set<AccountBalanceId> customersOfRecorded = new LinkedHashSet<>();
    private final Set<AccountBalanceId> sendersOfRefused = new LinkedHashSet<>();
    private final List<LedgerTransaction> transactions = new ArrayList<>();
    private final List<RefusedTransaction> refusals = new ArrayList<>();
    private final List<LedgerAnswer> answers = new ArrayList<>();

    /** Needs what the ledger has for all transfers of the group, and the balances of all their customers. */
    public RequestGroup(LedgerRecords before, List<AccountBalance> balances) {
        this.balancesBefore = balances.stream().collect(Collectors.toMap(AccountBalance::id, Function.identity()));
        this.balances = new HashMap<>(balancesBefore);
        this.recorded = before.transactions().stream()
                .collect(Collectors.groupingBy(
                        LedgerTransaction::transferId, HashMap::new, Collectors.toCollection(ArrayList::new)));
        this.refused = new HashMap<>(before.refusals());
    }

    /** A wrong request gets its answer, and changes nothing for the others. */
    public void add(LedgerRequest request) {
        List<LedgerTransaction> known = recorded.computeIfAbsent(request.transferId(), id -> new ArrayList<>());
        try {
            LedgerTransactions wanted = Bookkeeping.transactionsOf(request, known);
            if (wanted.areAmong(known)) {
                answers.add(new LedgerAnswer.Recorded());
                return;
            }
            Bookkeeping.requireInOrder(request, known);
            RefusalReason refusal = refused.get(request.transferId());
            if (refusal != null) {
                answers.add(new LedgerAnswer.Refused(refusal));
                return;
            }
            Set<AccountBalanceId> customers = new HashSet<>(request.customers());
            known.forEach(transaction -> customers.addAll(transaction.customers()));
            Set<AccountBalanceId> unknown = new HashSet<>(customers);
            unknown.removeAll(balances.keySet());
            if (!unknown.isEmpty()) {
                throw new UnknownAccountException(unknown);
            }
            List<AccountBalance> after = current(customers).stream().map(wanted::applyTo).toList();
            List<AccountBalanceId> overdrawn = after.stream()
                    .filter(AccountBalance::isOverdrawn)
                    .map(AccountBalance::id)
                    .toList();
            if (!overdrawn.isEmpty()) {
                RefusalReason reason = RefusalReason.INSUFFICIENT_FUNDS;
                sendersOfRefused.addAll(overdrawn);
                refused.put(request.transferId(), reason);
                wanted.all().forEach(transaction -> refusals.add(new RefusedTransaction(transaction, reason)));
                answers.add(new LedgerAnswer.Refused(reason));
                return;
            }
            for (AccountBalance balance : after) {
                if (balance.posted().compareTo(TOO_LARGE) >= 0) {
                    throw new InvalidLedgerRequestException(
                            Field.AMOUNT, balance.posted().toPlainString());
                }
            }
            after.forEach(balance -> balances.put(balance.id(), balance));
            customersOfRecorded.addAll(customers);
            known.addAll(wanted.all());
            transactions.addAll(wanted.all());
            answers.add(new LedgerAnswer.Recorded());
        } catch (WrongRequestException wrong) {
            answers.add(new LedgerAnswer.Wrong(wrong));
        }
    }

    public Prepared prepared() {
        return new Prepared(
                current(customersOfRecorded).stream()
                        .map(after -> new BalanceChange(Objects.requireNonNull(balancesBefore.get(after.id())), after))
                        .toList(),
                List.copyOf(transactions),
                List.copyOf(refusals),
                current(sendersOfRefused),
                new LedgerRecords(recorded.values().stream().flatMap(List::stream).collect(Collectors.toSet()), refused),
                List.copyOf(answers));
    }

    private List<AccountBalance> current(Set<AccountBalanceId> ids) {
        return ids.stream().map(id -> Objects.requireNonNull(balances.get(id))).toList();
    }
}
