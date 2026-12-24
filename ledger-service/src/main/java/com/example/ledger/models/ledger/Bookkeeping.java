package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.exception.MissingParentException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

/**
 * Turns what happens to a payment into ledger transactions. The types it uses decide which of our own accounts the money
 * passes through, and no other app knows them.
 */
public final class Bookkeeping {

    private Bookkeeping() {}

    /** The recorded ones are those of this transfer. A post, for example, finishes the holds among them. */
    public static LedgerTransactions transactionsOf(LedgerRequest request, List<LedgerTransaction> recorded) {
        String id = request.transferId();
        Holds holds = Holds.among(recorded);
        List<? extends LedgerTransaction> transactions =
                switch (request) {
                    case LedgerRequest.Hold(_, Payment payment) ->
                        payment.movementsTo(payment.receiver().whileHeld(payment.receiverCurrency())).stream()
                                .map(movement -> new LedgerTransaction.Hold(id, movement))
                                .toList();
                    case LedgerRequest.HoldSent(_, String sender, BigDecimal amount, BigDecimal fee, Currency currency) ->
                        List.of(new LedgerTransaction.Hold(
                                id,
                                new Movement(
                                        new LedgerAccount.Customer(sender),
                                        new LedgerAccount.Exchange(currency),
                                        amount,
                                        fee,
                                        currency)));
                    case LedgerRequest.HoldPayout(_, var bank, BigDecimal amount, Currency currency) -> {
                        requireParent(holds.areFor(LedgerAccount.Exchange.class), request);
                        yield List.of(new LedgerTransaction.Hold(
                                id,
                                new Movement(
                                        new LedgerAccount.Exchange(currency),
                                        new LedgerAccount.BankClearing(bank, currency),
                                        amount,
                                        BigDecimal.ZERO,
                                        currency)));
                    }
                    case LedgerRequest.Pay(_, Payment payment) -> moves(id, payment);
                    case LedgerRequest.PayHeld(_, Payment payment) -> {
                        List<LedgerTransaction.Move> moves = moves(id, payment);
                        requireParent(
                                holds.arePaidBy(moves) && !holds.areFor(LedgerAccount.BankClearing.class), request);
                        yield Stream.concat(holds.cancelled().stream(), moves.stream()).toList();
                    }
                    case LedgerRequest.Post _ -> {
                        requireParent(holds.areFor(LedgerAccount.BankClearing.class), request);
                        yield holds.all().stream().map(LedgerTransaction.Post::new).toList();
                    }
                    case LedgerRequest.Cancel _ -> {
                        requireParent(!holds.all().isEmpty(), request);
                        yield holds.cancelled();
                    }
                    case LedgerRequest.Reverse _ -> {
                        List<LedgerTransaction.Reverse> reversed = recorded.stream()
                                .filter(LedgerTransaction.Post.class::isInstance)
                                .map(post -> new LedgerTransaction.Reverse((LedgerTransaction.Post) post))
                                .toList();
                        requireParent(!reversed.isEmpty(), request);
                        yield reversed;
                    }
                };
        return new LedgerTransactions(List.copyOf(transactions));
    }

    private static List<LedgerTransaction.Move> moves(String transferId, Payment payment) {
        if (!(payment.receiver() instanceof Receiver.Customer(String accountId))) {
            throw new InvalidLedgerRequestException(Field.RECEIVER, transferId);
        }
        return payment.movementsTo(new LedgerAccount.Customer(accountId)).stream()
                .map(movement -> new LedgerTransaction.Move(transferId, movement))
                .toList();
    }

    private static void requireParent(boolean found, LedgerRequest request) {
        if (!found) {
            throw new MissingParentException(request.transferId(), request.getClass().getSimpleName());
        }
    }
}
