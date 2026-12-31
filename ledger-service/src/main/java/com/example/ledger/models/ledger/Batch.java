package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.exception.UnknownAccountException;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.models.accountbalance.AccountBalance;
import com.example.ledger.models.accountbalance.BalanceChange;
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

    private final Map<OutsideAccount, String> outsideAccounts;
    private final Map<AccountBalanceId, AccountBalance> balancesBefore;
    private final Map<AccountBalanceId, AccountBalance> balancesNow;
    private final Map<ClientId, RecordedPayment> recordedPayments;
    private final Map<ClientId, RefusalReason> refusalReasons;

    private final Set<AccountBalanceId> changedCustomers = new LinkedHashSet<>();
    private final Set<AccountBalanceId> customersToCheck = new LinkedHashSet<>();
    private final List<LedgerTransaction> newTransactions = new ArrayList<>();
    private final List<RefusedPayment> refusedPayments = new ArrayList<>();
    private final List<LedgerResult> results = new ArrayList<>();

    /**
     * Needs what is recorded for all payments of the batch, the balances of all their customers, and the account ids of the
     * people outside who have one.
     */
    public Batch(PaymentHistory paymentHistory, List<AccountBalance> balances, Map<OutsideAccount, String> outsideAccounts) {
        balancesBefore = balances.stream().collect(Collectors.toMap(AccountBalance::id, Function.identity()));
        balancesNow = new HashMap<>(balancesBefore);
        recordedPayments = new HashMap<>(paymentHistory.payments());
        refusalReasons = new HashMap<>(paymentHistory.refusals());
        this.outsideAccounts = Map.copyOf(outsideAccounts);
    }

    // A wrong request changes nothing for the others.
    /** Works out the result of the request and what it changes. */
    public void record(LedgerRequest request) {
        ClientId clientId = request.clientId();
        RecordedPayment paymentBefore = recordedPayments.getOrDefault(clientId, new RecordedPayment(Set.of()));
        try {
            List<LedgerTransaction> wanted = request.transactions(paymentBefore, outsideAccounts);
            if (!paymentBefore.recordedBy(request).isEmpty()) {
                paymentBefore.requireSame(request, wanted);
                results.add(new LedgerResult.Recorded());
                return;
            }
            RecordedPayment paymentAfter = paymentBefore.with(wanted);
            // Without this, money in transit could be delivered and also returned.
            if (paymentAfter.takesTooMuch()) {
                throw paymentBefore.cannotBeFollowedBy(request);
            }
            RefusalReason existingRefusal = refusalReasons.get(clientId);
            if (existingRefusal != null) {
                results.add(new LedgerResult.Refused(existingRefusal));
                return;
            }

            Set<AccountBalanceId> customers = paymentAfter.customers();
            Set<AccountBalanceId> unknown = new HashSet<>(customers);
            unknown.addAll(request.customers());
            unknown.removeAll(balancesNow.keySet());
            if (!unknown.isEmpty()) {
                throw new UnknownAccountException(unknown.size());
            }

            List<AccountBalance> balancesAfter = balancesNowOf(customers).stream()
                    .map(balance -> balance.after(wanted))
                    .toList();
            List<AccountBalanceId> tooLittle = balancesAfter.stream()
                    .filter(AccountBalance::isOverdrawn)
                    .map(AccountBalance::id)
                    .toList();
            if (!tooLittle.isEmpty()) {
                customersToCheck.addAll(tooLittle);
                refuse(clientId, RefusalReason.INSUFFICIENT_FUNDS);
                return;
            }
            for (AccountBalance balance : balancesAfter) {
                if (balance.balance().compareTo(TOO_LARGE) >= 0) {
                    customersToCheck.add(balance.id());
                    throw new InvalidLedgerRequestException(
                            Field.AMOUNT, balance.balance().toPlainString());
                }
            }

            balancesAfter.forEach(balance -> balancesNow.put(balance.id(), balance));
            changedCustomers.addAll(customers);
            recordedPayments.put(clientId, paymentAfter);
            newTransactions.addAll(wanted);
            results.add(new LedgerResult.Recorded());
        } catch (WrongRequestException wrong) {
            results.add(new LedgerResult.WrongRequest(wrong));
        }
    }

    /** Says what the ledger has for the request, and does not work out one that it does not have, because that could fail. */
    public void confirm(LedgerRequest request, boolean closeIfMissing) {
        ClientId clientId = request.clientId();
        RecordedPayment payment = recordedPayments.getOrDefault(clientId, new RecordedPayment(Set.of()));
        RefusalReason existingRefusal = refusalReasons.get(clientId);
        try {
            if (!payment.recordedBy(request).isEmpty()) {
                payment.requireSame(request, request.transactions(payment, outsideAccounts));
                results.add(new LedgerResult.Recorded());
                return;
            }
            if (existingRefusal != null) {
                results.add(new LedgerResult.Refused(existingRefusal));
                return;
            }
            if (!closeIfMissing) {
                results.add(new LedgerResult.Missing());
                return;
            }
            switch (request) {
                case LedgerRequest.Pay _, LedgerRequest.Send _ -> refuse(clientId, RefusalReason.CLOSED);
                case LedgerRequest.Deliver _, LedgerRequest.Return _ ->
                    throw new InvalidLedgerRequestException(Field.CLOSE_IF_MISSING, request.getClass().getSimpleName());
            }
        } catch (WrongRequestException wrong) {
            results.add(new LedgerResult.WrongRequest(wrong));
        } catch (StackOverflowError failed) {
            // The stack is free again, and nothing has changed, so the others still get their answers.
            results.add(new LedgerResult.Unanswered(failed));
        }
    }

    /** One for each request, in the same order. */
    public List<LedgerResult> results() {
        return List.copyOf(results);
    }

    public List<BalanceChange> balanceChanges() {
        return balancesNowOf(changedCustomers).stream()
                .map(now -> new BalanceChange(Objects.requireNonNull(balancesBefore.get(now.id())), now))
                .toList();
    }

    public List<LedgerTransaction> newTransactions() {
        return List.copyOf(newTransactions);
    }

    public List<RefusedPayment> refusedPayments() {
        return List.copyOf(refusedPayments);
    }

    /** The balances that made an answer a no. The answer is right only if the database has the same ones. */
    public List<AccountBalance> balancesToCheck() {
        return balancesNowOf(customersToCheck);
    }

    /** Nothing to save, and an answer that stands for something saved before. */
    public boolean onlyRepeats() {
        return newTransactions.isEmpty()
                && refusedPayments.isEmpty()
                && results.stream().anyMatch(result -> result instanceof LedgerResult.Recorded || result instanceof LedgerResult.Refused);
    }

    private void refuse(ClientId clientId, RefusalReason reason) {
        refusalReasons.put(clientId, reason);
        refusedPayments.add(new RefusedPayment(clientId, reason));
        results.add(new LedgerResult.Refused(reason));
    }

    private List<AccountBalance> balancesNowOf(Set<AccountBalanceId> ids) {
        return ids.stream().map(id -> Objects.requireNonNull(balancesNow.get(id))).toList();
    }
}
