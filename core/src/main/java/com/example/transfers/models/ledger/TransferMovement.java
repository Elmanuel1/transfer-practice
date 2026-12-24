package com.example.transfers.models.ledger;

import com.example.transfers.models.transfer.ScheduledTransfer;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.transfer.BankTransfer;
import com.example.transfers.models.transfer.CompletedTransfer;
import com.example.transfers.models.quote.Counterparty;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.quote.TransferOrder;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The ledger transactions of each step of a transfer: one, or one per currency when it converts. Our exchange accounts
 * stand between the currencies, so each one still adds up to zero in one currency.
 */
public final class TransferMovement {

    private static final String BANK_CLEARING = "bank_clearing_";
    private static final String IN_TRANSIT = "in_transit_";
    private static final String FEE_INCOME = "fee_income_";
    private static final String EXCHANGE = "exchange_";

    private TransferMovement() {}

    public static List<LedgerTransaction> hold(Transfer transfer) {
        return withFixedAmounts(
                transfer, transactions(transfer, LedgerTransactionKind.HOLD, null, moneyOut(transfer)));
    }

    /** The other half of the hold of a repriced transfer: what the receiver gets is known now. */
    public static List<LedgerTransaction> holdReceived(BankTransfer transfer) {
        return hold(transfer).stream()
                .filter(held -> held.currency() != transfer.order().currency())
                .toList();
    }

    public static List<LedgerTransaction> post(BankTransfer transfer) {
        return transactions(transfer, LedgerTransactionKind.POST, LedgerTransactionKind.HOLD, moneyOut(transfer));
    }

    /** Releases the whole hold, the fee too. */
    public static List<LedgerTransaction> cancel(Transfer transfer) {
        List<LedgerEntry> released =
                moneyOut(transfer).stream().map(LedgerEntry::negated).toList();
        return withFixedAmounts(
                transfer,
                transactions(transfer, LedgerTransactionKind.CANCEL, LedgerTransactionKind.HOLD, released));
    }

    /** The bank sent the money back. The fee stays with us. */
    public static List<LedgerTransaction> giveBack(BankTransfer transfer) {
        return transactions(
                transfer,
                LedgerTransactionKind.REVERSE,
                LedgerTransactionKind.POST,
                moneyBack(transfer, transfer.order().amount(), transfer.price().receivedAmount()));
    }

    public static List<LedgerTransaction> move(CompletedTransfer transfer) {
        return transactions(transfer, LedgerTransactionKind.MOVE, null, moneyOut(transfer));
    }

    // Before a repriced transfer is sent, only the sender's side is held: what the receiver gets can still change.
    private static List<LedgerTransaction> withFixedAmounts(Transfer transfer, List<LedgerTransaction> transactions) {
        if (!(transfer instanceof ScheduledTransfer scheduled) || !scheduled.isRepriced()) {
            return transactions;
        }
        return transactions.stream()
                .filter(transaction -> transaction.currency() == transfer.order().currency())
                .toList();
    }

    private static List<LedgerEntry> moneyOut(Transfer transfer) {
        TransferOrder order = transfer.order();
        BigDecimal fee = transfer.price().fee();
        List<LedgerEntry> entries =
                new ArrayList<>(moneyBack(
                        transfer,
                        order.amount().negate(),
                        transfer.price().receivedAmount().negate()));
        entries.add(new LedgerEntry(order.accountId(), fee.negate(), order.currency()));
        entries.add(new LedgerEntry(FEE_INCOME + order.currency(), fee, order.currency()));
        return entries;
    }

    // Negative amounts move the money out. A hold never names the receiving account: nothing of theirs is held.
    private static List<LedgerEntry> moneyBack(Transfer transfer, BigDecimal amount, BigDecimal receiverAmount) {
        TransferOrder order = transfer.order();
        Price price = transfer.price();
        String receiver =
                switch (order.counterparty()) {
                    case Counterparty.OurAccount(String accountId) ->
                        transfer instanceof CompletedTransfer ? accountId : IN_TRANSIT + price.receivedCurrency();
                    case Counterparty.Outside _ ->
                        BANK_CLEARING + transfer.quote().bank() + "_" + price.receivedCurrency();
                };
        LedgerEntry sent = new LedgerEntry(order.accountId(), amount, order.currency());
        LedgerEntry received = new LedgerEntry(receiver, receiverAmount.negate(), price.receivedCurrency());
        if (!transfer.isConverted()) {
            return List.of(sent, received);
        }
        return List.of(
                sent,
                new LedgerEntry(EXCHANGE + order.currency(), amount.negate(), order.currency()),
                new LedgerEntry(EXCHANGE + price.receivedCurrency(), receiverAmount, price.receivedCurrency()),
                received);
    }

    // One transaction per currency, with one entry per account. An entry of zero moves no money, so it is left out.
    private static List<LedgerTransaction> transactions(
            Transfer transfer,
            LedgerTransactionKind kind,
            @Nullable LedgerTransactionKind resolves,
            List<LedgerEntry> entries) {
        Currency home = transfer.order().currency();
        Map<Currency, Map<String, BigDecimal>> byCurrency = entries.stream()
                .collect(Collectors.groupingBy(
                        LedgerEntry::currency,
                        TreeMap::new,
                        Collectors.groupingBy(
                                LedgerEntry::accountId, TreeMap::new, Collectors.reducing(BigDecimal.ZERO, LedgerEntry::amount, BigDecimal::add))));
        List<LedgerTransaction> transactions = new ArrayList<>();
        byCurrency.forEach((currency, amounts) -> {
            String suffix = currency == home ? "" : ":" + currency;
            List<LedgerEntry> moved = amounts.entrySet().stream()
                    .filter(entry -> entry.getValue().signum() != 0)
                    .map(entry -> new LedgerEntry(entry.getKey(), entry.getValue(), currency))
                    .toList();
            if (!moved.isEmpty()) {
                transactions.add(new LedgerTransaction(
                        transfer.id() + ":" + kind + suffix,
                        transfer.id(),
                        kind,
                        resolves == null ? null : transfer.id() + ":" + resolves + suffix,
                        currency,
                        moved));
            }
        });
        return List.copyOf(transactions);
    }
}
