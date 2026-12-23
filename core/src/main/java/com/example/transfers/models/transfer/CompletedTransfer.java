package com.example.transfers.models.transfer;

import com.example.transfers.models.account.BalanceId;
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
    public List<BalanceId> customerBalances() {
        return List.of(
                new BalanceId(order().accountId(), order().currency()),
                new BalanceId(order().counterparty().reference(), price.receivedCurrency()));
    }
}
