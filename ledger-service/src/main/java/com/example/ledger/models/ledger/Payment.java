package com.example.ledger.models.ledger;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;

/** What the sender pays and what the receiver gets. The fee is in the currency of the sender, on top of the sent amount. */
public record Payment(
        String senderAccountId,
        BigDecimal sentAmount,
        BigDecimal fee,
        Currency senderCurrency,
        Receiver receiver,
        BigDecimal receivedAmount,
        Currency receiverCurrency) {

    /** Each currency adds up to zero on its own, so our exchange accounts stand between two of them. */
    List<Movement> movementsTo(LedgerAccount account) {
        LedgerAccount sender = new LedgerAccount.Customer(senderAccountId);
        if (senderCurrency == receiverCurrency) {
            return List.of(new Movement(sender, account, sentAmount, fee, senderCurrency));
        }
        return List.of(
                new Movement(sender, new LedgerAccount.Exchange(senderCurrency), sentAmount, fee, senderCurrency),
                new Movement(
                        new LedgerAccount.Exchange(receiverCurrency),
                        account,
                        receivedAmount,
                        BigDecimal.ZERO,
                        receiverCurrency));
    }
}
