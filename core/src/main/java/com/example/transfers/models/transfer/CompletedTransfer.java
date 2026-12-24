package com.example.transfers.models.transfer;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.quote.Counterparty;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.util.List;

/** The money is in another of our accounts. */
public record CompletedTransfer(String id, Quote quote, Price price) implements Transfer {

    @Override
    public TransferStatus status() {
        return TransferStatus.COMPLETED;
    }

    @Override
    public List<AccountBalanceId> customerBalances() {
        AccountBalanceId sender = new AccountBalanceId(order().accountId(), order().currency());
        return order().counterparty() instanceof Counterparty.OurAccount(String receiver)
                ? List.of(sender, new AccountBalanceId(receiver, price.receivedCurrency()))
                : List.of(sender);
    }
}
