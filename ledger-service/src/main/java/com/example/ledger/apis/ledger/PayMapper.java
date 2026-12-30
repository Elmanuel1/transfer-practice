package com.example.ledger.apis.ledger;

import static com.example.ledger.apis.ledger.LedgerRequestMapper.toAmount;

import com.example.ledger.exception.InvalidLedgerRequestException;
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
        Currency currency = Currency.valueOf(pay.getSenderCurrency());
        Currency receiverCurrency = Currency.valueOf(pay.getReceiverCurrency());
        String sender = pay.getSenderAccountId();
        String receiver = pay.getReceiverAccountId();
        Amount sent = toAmount(pay.getSentAmount(), currency);
        Amount received = toAmount(pay.getReceivedAmount(), receiverCurrency);
        if (currency == receiverCurrency && !sent.equals(received)) {
            throw new InvalidLedgerRequestException(Field.AMOUNT, received.value().toPlainString());
        }
        if (currency == receiverCurrency && receiver.equals(sender)) {
            throw new InvalidLedgerRequestException(Field.RECEIVER, receiver);
        }
        return new LedgerRequest.Pay(
                id, new SentMoney(sender, sent, toAmount(pay.getFee(), currency).value()), receiver, received);
    }
}
