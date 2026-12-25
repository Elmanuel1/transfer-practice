package com.example.ledger.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * One movement of money: a debit of one account and a credit of another.
 *
 * @param sender who pays in the end. The credit has it as its other account
 * @param receiver who gets the money in the end. The debit has it as its other account
 * @param receiverCurrency what the receiver gets in the end. Money in transit still has the currency of the sender
 * @param payingBank the bank that will pay someone outside. Only money that waits for a bank has one
 */
public record LedgerTransaction(
        ClientId clientId,
        LedgerAccount from,
        LedgerAccount to,
        Amount amount,
        LedgerAccount sender,
        LedgerAccount receiver,
        Currency receiverCurrency,
        Optional<Bank> payingBank,
        Description description) {

    /** Money that does not wait for a bank. */
    LedgerTransaction(
            ClientId clientId,
            LedgerAccount from,
            LedgerAccount to,
            Amount amount,
            LedgerAccount sender,
            LedgerAccount receiver,
            Currency receiverCurrency,
            Description description) {
        this(clientId, from, to, amount, sender, receiver, receiverCurrency, Optional.empty(), description);
    }

    /** The same money, back to where it came from. */
    LedgerTransaction returned() {
        Description why = description == Description.FEE ? Description.FEE_RETURNED : Description.RETURNED;
        return new LedgerTransaction(clientId, to, from, amount, receiver, sender, amount.currency(), why);
    }

    /** The balances that it changes. Our own accounts store none. */
    Set<AccountBalanceId> customers() {
        return Stream.of(from, to)
                .filter(LedgerAccount.Customer.class::isInstance)
                .map(customer -> new AccountBalanceId(customer.id(), amount.currency()))
                .collect(Collectors.toSet());
    }

    /** Such as acc_1 to in_transit. */
    public String movement() {
        return from.id() + " to " + to.id();
    }
}
