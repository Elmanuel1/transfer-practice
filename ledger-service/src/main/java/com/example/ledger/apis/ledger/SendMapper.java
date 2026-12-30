package com.example.ledger.apis.ledger;

import static com.example.ledger.apis.ledger.LedgerRequestMapper.toAmount;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.generated.Send;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.OutsideAccount;
import com.example.ledger.models.ledger.Receiver;
import com.example.ledger.models.ledger.SentMoney;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;

final class SendMapper {

    private SendMapper() {}

    static LedgerRequest toSend(ClientId id, Send send) {
        Currency currency = Currency.valueOf(send.getSenderCurrency());
        Currency receiverCurrency = Currency.valueOf(send.getReceiverCurrency());
        String sender = send.getSenderAccountId();
        Receiver receiver =
                switch (send.getReceiverCase()) {
                    case RECEIVER_ACCOUNT_ID -> new Receiver.Customer(send.getReceiverAccountId());
                    case RECEIVER_OUTSIDE ->
                        new Receiver.Outside(new OutsideAccount(
                                send.getReceiverOutside().getName(),
                                send.getReceiverOutside().getBank(),
                                send.getReceiverOutside().getAccountNumber()),
                                Bank.valueOf(send.getPayingBank()));
                    case RECEIVER_NOT_SET ->
                        throw new InvalidLedgerRequestException(Field.RECEIVER, send.getReceiverCase().name());
                };
        if (currency == receiverCurrency && receiver.equals(new Receiver.Customer(sender))) {
            throw new InvalidLedgerRequestException(Field.RECEIVER, InvalidLedgerRequestException.NOT_SHOWN);
        }
        return new LedgerRequest.Send(
                id,
                new SentMoney(
                        sender,
                        toAmount(send.getSentAmount(), currency),
                        toAmount(send.getFee(), currency).value()),
                receiver,
                receiverCurrency);
    }
}
