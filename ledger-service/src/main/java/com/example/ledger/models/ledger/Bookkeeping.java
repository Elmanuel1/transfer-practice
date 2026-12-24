package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.exception.RequestOutOfOrderException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Turns what happens to a payment into ledger transactions. The types it uses decide which of our own accounts the money
 * passes through, and no other app knows them.
 */
public final class Bookkeeping {

    private Bookkeeping() {}

    /** The recorded ones are all those of this transfer. A post, for example, finishes the holds among them. */
    public static LedgerTransactions transactionsOf(LedgerRequest request, List<LedgerTransaction> recorded) {
        String id = request.transferId();
        List<LedgerTransaction.Hold> holds = only(LedgerTransaction.Hold.class, recorded);
        List<? extends LedgerTransaction> transactions =
                switch (request) {
                    case LedgerRequest.Hold(_, Payment payment) -> holds(id, payment);
                    case LedgerRequest.HoldSent(_, String sender, BigDecimal amount, BigDecimal fee, Currency currency) ->
                        List.of(new LedgerTransaction.Hold(
                                id,
                                new Movement(
                                        new LedgerAccount.Customer(sender),
                                        new LedgerAccount.Exchange(currency),
                                        amount,
                                        fee,
                                        currency)));
                    case LedgerRequest.HoldPayout(_, var bank, BigDecimal amount, Currency currency) ->
                        List.of(new LedgerTransaction.Hold(
                                id,
                                new Movement(
                                        new LedgerAccount.Exchange(currency),
                                        new LedgerAccount.BankClearing(bank, currency),
                                        amount,
                                        BigDecimal.ZERO,
                                        currency)));
                    case LedgerRequest.Pay(_, Payment payment) -> moves(id, payment);
                    case LedgerRequest.PayHeld(_, Payment payment) ->
                        Stream.concat(holds.stream().map(LedgerTransaction.Cancel::new), moves(id, payment).stream())
                                .toList();
                    case LedgerRequest.Post _ ->
                        holds.stream().map(LedgerTransaction.Post::new).toList();
                    // Once the money was moved, the cancel of its hold is part of that, and not a cancelled payment.
                    case LedgerRequest.Cancel _ ->
                        only(LedgerTransaction.Move.class, recorded).isEmpty()
                                ? holds.stream().map(LedgerTransaction.Cancel::new).toList()
                                : List.of();
                    case LedgerRequest.Reverse _ ->
                        only(LedgerTransaction.Post.class, recorded).stream()
                                .map(LedgerTransaction.Reverse::new)
                                .toList();
                };
        return new LedgerTransactions(List.copyOf(transactions));
    }

    /** Whether a request that is not a repeat can still happen. Without this, a transfer could take its money twice. */
    public static void requireInOrder(LedgerRequest request, List<LedgerTransaction> recorded) {
        List<LedgerTransaction.Hold> holds = only(LedgerTransaction.Hold.class, recorded);
        boolean isOpen = !holds.isEmpty() && holds.size() == recorded.size();
        boolean inOrder =
                switch (request) {
                    case LedgerRequest.Hold _, LedgerRequest.HoldSent _, LedgerRequest.Pay _ -> recorded.isEmpty();
                    case LedgerRequest.HoldPayout payout ->
                        isOpen
                                && holds.stream()
                                        .map(LedgerTransaction.Hold::movement)
                                        .allMatch(held -> held.to() instanceof LedgerAccount.Exchange
                                                && held.currency() != payout.receiverCurrency());
                    case LedgerRequest.PayHeld(String id, Payment payment) -> {
                        // Until the rate is known, only the side of the sender is held, on our exchange account.
                        List<LedgerTransaction.Hold> whole = holds(id, payment);
                        List<LedgerTransaction.Hold> sent = whole.stream()
                                .filter(hold -> hold.movement().to() instanceof LedgerAccount.Exchange)
                                .toList();
                        yield isOpen && (Set.copyOf(holds).equals(Set.copyOf(whole)) || holds.equals(sent));
                    }
                    case LedgerRequest.Post _ ->
                        isOpen
                                && holds.stream()
                                        .anyMatch(hold -> hold.movement().to() instanceof LedgerAccount.BankClearing);
                    case LedgerRequest.Cancel _ -> isOpen;
                    case LedgerRequest.Reverse _ ->
                        recorded.stream().anyMatch(LedgerTransaction.Post.class::isInstance)
                                && recorded.stream().noneMatch(LedgerTransaction.Reverse.class::isInstance);
                };
        if (!inOrder) {
            throw new RequestOutOfOrderException(
                    request.transferId(),
                    request.getClass().getSimpleName(),
                    recorded.stream().map(LedgerTransaction::kind).toList());
        }
    }

    private static List<LedgerTransaction.Hold> holds(String transferId, Payment payment) {
        return payment.movementsTo(payment.receiver().whileHeld(payment.receiverCurrency())).stream()
                .map(movement -> new LedgerTransaction.Hold(transferId, movement))
                .toList();
    }

    private static List<LedgerTransaction.Move> moves(String transferId, Payment payment) {
        if (!(payment.receiver() instanceof Receiver.Customer(String accountId))) {
            throw new InvalidLedgerRequestException(Field.RECEIVER, transferId);
        }
        return payment.movementsTo(new LedgerAccount.Customer(accountId)).stream()
                .map(movement -> new LedgerTransaction.Move(transferId, movement))
                .toList();
    }

    private static <T extends LedgerTransaction> List<T> only(Class<T> type, List<LedgerTransaction> recorded) {
        return recorded.stream().filter(type::isInstance).map(type::cast).toList();
    }
}
