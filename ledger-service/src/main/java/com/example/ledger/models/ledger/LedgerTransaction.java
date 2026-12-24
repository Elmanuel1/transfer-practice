package com.example.ledger.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * One movement of money, or the end of one. A post, a cancel and a reversal have no amounts of their own, so they cannot
 * differ from what they finish or take back.
 */
public sealed interface LedgerTransaction {

    record Hold(String transferId, Movement movement) implements LedgerTransaction {}

    record Move(String transferId, Movement movement) implements LedgerTransaction {}

    record Post(Hold hold) implements LedgerTransaction {}

    record Cancel(Hold hold) implements LedgerTransaction {}

    record Reverse(Post post) implements LedgerTransaction {}

    default LedgerTransactionKind kind() {
        return switch (this) {
            case Hold _ -> LedgerTransactionKind.HOLD;
            case Move _ -> LedgerTransactionKind.MOVE;
            case Post _ -> LedgerTransactionKind.POST;
            case Cancel _ -> LedgerTransactionKind.CANCEL;
            case Reverse _ -> LedgerTransactionKind.REVERSE;
        };
    }

    /** The transaction that this one finishes or takes back. */
    default Optional<LedgerTransaction> parent() {
        return switch (this) {
            case Hold _, Move _ -> Optional.empty();
            case Post(Hold hold) -> Optional.of(hold);
            case Cancel(Hold hold) -> Optional.of(hold);
            case Reverse(Post post) -> Optional.of(post);
        };
    }

    default String transferId() {
        return switch (this) {
            case Hold hold -> hold.transferId;
            case Move move -> move.transferId;
            case Post(Hold hold) -> hold.transferId;
            case Cancel(Hold hold) -> hold.transferId;
            case Reverse(Post(Hold hold)) -> hold.transferId;
        };
    }

    /** What was moved or held first. For a reversal, that is the payment that it takes back. */
    default Movement movement() {
        return switch (this) {
            case Hold hold -> hold.movement;
            case Move move -> move.movement;
            case Post(Hold hold) -> hold.movement;
            case Cancel(Hold hold) -> hold.movement;
            case Reverse(Post(Hold hold)) -> hold.movement;
        };
    }

    static LedgerTransaction of(LedgerTransactionKind kind, String transferId, Movement movement) {
        Hold hold = new Hold(transferId, movement);
        return switch (kind) {
            case HOLD -> hold;
            case MOVE -> new Move(transferId, movement);
            case POST -> new Post(hold);
            case CANCEL -> new Cancel(hold);
            case REVERSE -> new Reverse(new Post(hold));
        };
    }

    default List<LedgerEntry> entries() {
        return switch (this) {
            case Hold _, Move _, Post _ -> movement().entries();
            case Cancel _ -> movement().entries().stream().map(LedgerEntry::negated).toList();
            case Reverse _ -> movement().withoutFee().entries().stream().map(LedgerEntry::negated).toList();
        };
    }

    /**
     * Such as 7:HOLD, or 7:HOLD:PAYOUT for what our exchange account pays out in the other currency. The currency is not
     * in it, so the same request in another currency is an error, and not a second payment.
     */
    default String id() {
        String side = movement().from() instanceof LedgerAccount.Exchange ? ":PAYOUT" : "";
        return transferId() + ":" + kind() + side;
    }

    /** The balances of customers that this can change. Our own accounts store none. */
    default Set<AccountBalanceId> customers() {
        return Stream.of(movement().from(), movement().to())
                .filter(LedgerAccount.Customer.class::isInstance)
                .map(customer -> new AccountBalanceId(customer.id(), movement().currency()))
                .collect(Collectors.toSet());
    }

    /** The balance once this is recorded, overdrawn when there is too little money. */
    default AccountBalance applyTo(AccountBalance customer) {
        if (!customers().contains(customer.id())) {
            return customer;
        }
        Movement money = movement();
        boolean isSender = money.from().id().equals(customer.id().accountId());
        return switch (this) {
            case Hold _ -> customer.hold(money.total());
            case Post _ -> customer.payHeld(money.total());
            case Cancel _ -> customer.release(money.total());
            case Reverse _ -> customer.receive(money.amount());
            case Move _ -> isSender ? customer.pay(money.total()) : customer.receive(money.amount());
        };
    }
}
