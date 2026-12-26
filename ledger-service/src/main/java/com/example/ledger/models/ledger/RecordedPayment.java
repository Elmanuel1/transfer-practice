package com.example.ledger.models.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.ledger.exception.RequestOutOfOrderException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** All that the ledger has for one payment. */
public record RecordedPayment(Set<LedgerTransaction> all) {

    private static final Set<Description> BACK = EnumSet.of(Description.RETURNED, Description.FEE_RETURNED);

    public RecordedPayment {
        all = Set.copyOf(all);
    }

    RecordedPayment with(List<LedgerTransaction> more) {
        Set<LedgerTransaction> together = new HashSet<>(all);
        together.addAll(more);
        return new RecordedPayment(together);
    }

    /** The money that left the sender to wait in transit. */
    Optional<LedgerTransaction> sent() {
        return all.stream()
                .filter(transaction -> transaction.to() instanceof LedgerAccount.InTransit)
                .findFirst();
    }

    /** What the same request recorded before. It is the same request only if the money and the accounts are the same too. */
    Set<LedgerTransaction> recordedBy(LedgerRequest request) {
        boolean waited = sent().isPresent();
        return all.stream()
                .filter(transaction -> {
                    boolean back = BACK.contains(transaction.description());
                    boolean first = !back && (!waited || transaction.from() instanceof LedgerAccount.Customer);
                    return switch (request) {
                        case LedgerRequest.Pay _, LedgerRequest.Send _ -> first;
                        case LedgerRequest.Deliver _ -> !first && !back;
                        case LedgerRequest.Return _ -> back;
                    };
                })
                .collect(Collectors.toSet());
    }

    /** Throws when the ledger has the request with something else in it, such as another amount. */
    void requireSame(LedgerRequest request, List<LedgerTransaction> wanted) {
        if (!recordedBy(request).equals(Set.copyOf(wanted))) {
            throw new DifferentAmountsException(request.clientId().toString());
        }
    }

    /** Whether more has left an account of ours than has come in for this payment. A payment never uses other money. */
    boolean takesTooMuch() {
        return all.stream()
                .filter(out -> out.from() instanceof LedgerAccount.InTransit || out.from() instanceof LedgerAccount.BankClearing)
                .anyMatch(out -> all.stream()
                                .filter(other -> other.amount().currency() == out.amount().currency())
                                .map(other -> {
                                    BigDecimal value = other.amount().value();
                                    BigDecimal in = other.to().equals(out.from()) ? value : BigDecimal.ZERO;
                                    return other.from().equals(out.from()) ? in.subtract(value) : in;
                                })
                                .reduce(BigDecimal.ZERO, BigDecimal::add)
                                .signum()
                        < 0);
    }

    /** The receiver of money in transit is not one of them until it gets the money. */
    Set<AccountBalanceId> customers() {
        return all.stream()
                .flatMap(transaction -> transaction.customers().stream())
                .collect(Collectors.toSet());
    }

    RequestOutOfOrderException cannotBeFollowedBy(LedgerRequest request) {
        return new RequestOutOfOrderException(
                request.clientId().toString(),
                all.stream().map(LedgerTransaction::movement).sorted().toList(),
                request.getClass().getSimpleName());
    }
}
