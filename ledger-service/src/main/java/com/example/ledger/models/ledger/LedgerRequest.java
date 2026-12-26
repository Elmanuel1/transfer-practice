package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What one payment asks the ledger to do at one moment. All of it is recorded, or nothing. The request decides which of our
 * own accounts the money passes through, and no other app knows them.
 */
public sealed interface LedgerRequest {

    ClientId clientId();

    /** The outside accounts are the ids of those that the requests of the batch name, if they have an account. */
    List<LedgerTransaction> transactions(RecordedPayment recorded, Map<OutsideAccount, String> outsideAccounts);

    /** The customers it names. The receiver of money that is sent is one too, so that an unknown one is found at once. */
    default Set<AccountBalanceId> customers() {
        return switch (this) {
            case Pay(_, SentMoney sent, String receiver, Amount received) ->
                Set.of(sent.sender(), new AccountBalanceId(receiver, received.currency()));
            case Send(_, SentMoney sent, Receiver.Customer(String receiver), Currency currency) ->
                Set.of(sent.sender(), new AccountBalanceId(receiver, currency));
            case Send send -> Set.of(send.sent.sender());
            case Deliver _, Return _ -> Set.of();
        };
    }

    default Optional<OutsideAccount> outsideAccount() {
        return this instanceof Send(_, _, Receiver.Outside(OutsideAccount account, _), _)
                ? Optional.of(account)
                : Optional.empty();
    }

    /** Pays another customer at once. */
    record Pay(ClientId clientId, SentMoney sent, String receiverAccountId, Amount received) implements LedgerRequest {

        @Override
        public List<LedgerTransaction> transactions(RecordedPayment recorded, Map<OutsideAccount, String> outsideAccounts) {
            LedgerAccount sender = new LedgerAccount.Customer(sent.accountId());
            LedgerAccount receiver = new LedgerAccount.Customer(receiverAccountId);
            LedgerTransaction whole =
                    new LedgerTransaction(clientId, sender, receiver, sent.amount(), sender, receiver, received.currency(), Description.SENT);
            return Stream.concat(Bookkeeping.between(whole, received), Bookkeeping.feeOf(clientId, sent))
                    .toList();
        }
    }

    /** Takes the money from the sender. It waits in transit until it is delivered or returned. */
    record Send(ClientId clientId, SentMoney sent, Receiver receiver, Currency receiverCurrency) implements LedgerRequest {

        @Override
        public List<LedgerTransaction> transactions(RecordedPayment recorded, Map<OutsideAccount, String> outsideAccounts) {
            LedgerAccount sender = new LedgerAccount.Customer(sent.accountId());
            LedgerAccount to =
                    switch (receiver) {
                        case Receiver.Customer(String accountId) -> new LedgerAccount.Customer(accountId);
                        // Only a repeat can name an account that does not exist. Nothing recorded has this id.
                        case Receiver.Outside(OutsideAccount account, _) ->
                            new LedgerAccount.Outside(outsideAccounts.getOrDefault(account, "no_account"));
                    };
            Optional<Bank> payingBank =
                    receiver instanceof Receiver.Outside(_, Bank chosen) ? Optional.of(chosen) : Optional.empty();
            LedgerTransaction waits = new LedgerTransaction(
                    clientId, sender, new LedgerAccount.InTransit(), sent.amount(), sender, to, receiverCurrency, payingBank, Description.SENT);
            return Stream.concat(Stream.of(waits), Bookkeeping.feeOf(clientId, sent))
                    .toList();
        }
    }

    /** Gives the money in transit to the receiver. The bank is the one that paid someone outside. */
    record Deliver(ClientId clientId, Amount received, Optional<Bank> paidBy) implements LedgerRequest {

        @Override
        public List<LedgerTransaction> transactions(RecordedPayment recorded, Map<OutsideAccount, String> outsideAccounts) {
            LedgerTransaction money = Bookkeeping.sentBefore(this, recorded);
            if (!paidBy.equals(money.payingBank())) {
                throw new InvalidLedgerRequestException(Field.BANK, paidBy.map(Bank::name).orElse(""));
            }
            if (received.currency() != money.receiverCurrency()) {
                throw new InvalidLedgerRequestException(Field.CURRENCY, received.currency().name());
            }
            if (money.amount().currency() == received.currency() && !money.amount().equals(received)) {
                throw new InvalidLedgerRequestException(Field.AMOUNT, received.value().toPlainString());
            }
            LedgerAccount to = paidBy.<LedgerAccount>map(LedgerAccount.BankClearing::new).orElse(money.receiver());
            LedgerTransaction whole = new LedgerTransaction(
                    clientId, money.to(), to, money.amount(), money.sender(), money.receiver(), received.currency(), Description.SENT);
            return Bookkeeping.between(whole, received).toList();
        }
    }

    /** Gives the money back to the sender, and the fee too, unless a bank had paid the receiver before. */
    record Return(ClientId clientId, boolean afterDeliver) implements LedgerRequest {

        @Override
        public List<LedgerTransaction> transactions(RecordedPayment recorded, Map<OutsideAccount, String> outsideAccounts) {
            LedgerTransaction money = Bookkeeping.sentBefore(this, recorded);
            if (!afterDeliver) {
                return recorded.all().stream()
                        .filter(transaction -> transaction.from().equals(money.from()))
                        .map(LedgerTransaction::returned)
                        // The money before the fee, so that every statement shows them in the same order.
                        .sorted(Comparator.comparing(LedgerTransaction::description))
                        .toList();
            }
            LedgerTransaction paid = recorded.all().stream()
                    .filter(transaction -> transaction.to() instanceof LedgerAccount.BankClearing)
                    .findFirst()
                    .orElseThrow(() -> recorded.cannotBeFollowedBy(this));
            LedgerTransaction whole = new LedgerTransaction(
                    clientId, paid.to(), money.from(), paid.amount(), money.receiver(), money.sender(), money.amount().currency(), Description.RETURNED);
            return Bookkeeping.between(whole, money.amount()).toList();
        }
    }
}
