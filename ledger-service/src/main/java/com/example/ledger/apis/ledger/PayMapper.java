package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.Pay;
import com.example.ledger.models.ledger.Amount;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.SentMoney;
import com.example.transfers.models.currency.Currency;

final class PayMapper {

    private PayMapper() {}

    static LedgerRequest toPay(ClientId id, Pay pay) {
        Currency currency = Require.currency(pay.getSenderCurrency());
        String sender = Require.id(Field.SENDER_ACCOUNT_ID, pay.getSenderAccountId());
        String receiver = Require.id(Field.RECEIVER, pay.getReceiverAccountId());
        Amount sent = Require.amount(pay.getSentAmount(), currency);
        Amount received = Require.amount(pay.getReceivedAmount(), Require.currency(pay.getReceiverCurrency()));
        if (currency == received.currency()) {
            Require.that(sent.equals(received), Field.AMOUNT, received.value());
            Require.that(!receiver.equals(sender), Field.RECEIVER, receiver);
        }
        return new LedgerRequest.Pay(
                id, new SentMoney(sender, sent, Require.amountOrZero(pay.getFee(), currency).value()), receiver, received);
    }
}
