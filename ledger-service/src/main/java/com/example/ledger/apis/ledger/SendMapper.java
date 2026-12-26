package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.Send;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.OutsideAccount;
import com.example.ledger.models.ledger.Receiver;
import com.example.ledger.models.ledger.SentMoney;
import com.example.transfers.models.currency.Currency;

final class SendMapper {

    private SendMapper() {}

    static LedgerRequest toSend(ClientId id, Send send) {
        Currency currency = Require.currency(send.getSenderCurrency());
        Currency receiverCurrency = Require.currency(send.getReceiverCurrency());
        String sender = Require.id(Field.SENDER_ACCOUNT_ID, send.getSenderAccountId());
        Receiver receiver =
                switch (send.getReceiverCase()) {
                    case RECEIVER_ACCOUNT_ID -> new Receiver.Customer(Require.id(Field.RECEIVER, send.getReceiverAccountId()));
                    case RECEIVER_OUTSIDE ->
                        new Receiver.Outside(new OutsideAccount(
                                Require.text(Field.RECEIVER_NAME, send.getReceiverOutside().getName()),
                                Require.text(Field.RECEIVER_BANK, send.getReceiverOutside().getBank()),
                                Require.accountNumber(send.getReceiverOutside().getAccountNumber())),
                                Require.bank(send.getPayingBank()));
                    case RECEIVER_NOT_SET ->
                        throw new InvalidLedgerRequestException(Field.RECEIVER, send.getReceiverCase().name());
                };
        if (receiver instanceof Receiver.Customer) {
            Require.that(send.getPayingBank().isEmpty(), Field.BANK, Require.NOT_SHOWN);
        }
        if (currency == receiverCurrency) {
            Require.that(!receiver.equals(new Receiver.Customer(sender)), Field.RECEIVER, Require.NOT_SHOWN);
        }
        return new LedgerRequest.Send(
                id,
                new SentMoney(
                        sender,
                        Require.amount(send.getSentAmount(), currency),
                        Require.amountOrZero(send.getFee(), currency).value()),
                receiver,
                receiverCurrency);
    }
}
