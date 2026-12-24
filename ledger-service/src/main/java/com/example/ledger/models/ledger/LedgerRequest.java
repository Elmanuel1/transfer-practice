package com.example.ledger.models.ledger;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

/** What one transfer asks the ledger to do at one moment. All of it is recorded, or nothing. */
public sealed interface LedgerRequest {

    String transferId();

    record Hold(String transferId, Payment payment) implements LedgerRequest {}

    /** Holds what the sender pays. What the receiver gets is only known on the payment date. */
    record HoldSent(String transferId, String senderAccountId, BigDecimal sentAmount, BigDecimal fee, Currency senderCurrency)
            implements LedgerRequest {}

    /** Follows HoldSent, once the received amount is known and a bank will pay it. */
    record HoldPayout(String transferId, Bank bank, BigDecimal receivedAmount, Currency receiverCurrency)
            implements LedgerRequest {}

    record Pay(String transferId, Payment payment) implements LedgerRequest {}

    /** Pays another customer with the money that was held for it. */
    record PayHeld(String transferId, Payment payment) implements LedgerRequest {}

    /** The bank paid the receiver. */
    record Post(String transferId) implements LedgerRequest {}

    record Cancel(String transferId) implements LedgerRequest {}

    /** The bank sent the money back. The fee stays with us. */
    record Reverse(String transferId) implements LedgerRequest {}
}
