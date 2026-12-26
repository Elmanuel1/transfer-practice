package com.example.ledgerclient.models.ledger;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** What a transfer asks the ledger to do with the money. */
public sealed interface LedgerRequest {

    /** Pays another customer at once. The sender pays the sent amount and the fee. */
    record Pay(
            String senderAccountId,
            BigDecimal sentAmount,
            BigDecimal fee,
            Currency senderCurrency,
            String receiverAccountId,
            BigDecimal receivedAmount,
            Currency receiverCurrency)
            implements LedgerRequest {}

    /** Takes the sent amount and the fee from the sender. Without a paying bank, the receiver is a customer. */
    record Send(
            String senderAccountId,
            BigDecimal sentAmount,
            BigDecimal fee,
            Currency senderCurrency,
            Receiver receiver,
            Currency receiverCurrency,
            @Nullable Bank payingBank)
            implements LedgerRequest {}

    /** Gives the money to the receiver that send named. The currency and the bank are the same as in send. */
    record Deliver(BigDecimal receivedAmount, Currency receiverCurrency, @Nullable Bank payingBank) implements LedgerRequest {}

    /** Gives the money back to the sender. After deliver, the fee stays with us. */
    record Return(boolean afterDeliver) implements LedgerRequest {}
}
