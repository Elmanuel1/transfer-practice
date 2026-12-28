package com.example.ledger.apis.ledger;

import static com.example.ledger.apis.ledger.LedgerRequestMapper.VALIDATOR;
import static com.example.ledger.apis.ledger.LedgerRequestMapper.toAmount;
import static com.example.ledger.apis.ledger.LedgerRequestMapper.toCurrency;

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

    private static final int MAX_TEXT = 140;

    private SendMapper() {}

    static LedgerRequest toSend(ClientId id, Send send) {
        Currency currency = toCurrency(send.getSenderCurrency());
        Currency receiverCurrency = toCurrency(send.getReceiverCurrency());
        String sender = VALIDATOR.id(Field.SENDER_ACCOUNT_ID, send.getSenderAccountId());
        Receiver receiver =
                switch (send.getReceiverCase()) {
                    case RECEIVER_ACCOUNT_ID -> new Receiver.Customer(VALIDATOR.id(Field.RECEIVER, send.getReceiverAccountId()));
                    case RECEIVER_OUTSIDE ->
                        new Receiver.Outside(new OutsideAccount(
                                VALIDATOR.text(Field.RECEIVER_NAME, send.getReceiverOutside().getName(), MAX_TEXT),
                                VALIDATOR.text(Field.RECEIVER_BANK, send.getReceiverOutside().getBank(), MAX_TEXT),
                                VALIDATOR.accountNumber(Field.RECEIVER_ACCOUNT_NUMBER, send.getReceiverOutside().getAccountNumber())),
                                VALIDATOR.oneOf(Field.BANK, Bank.values(), send.getPayingBank()));
                    case RECEIVER_NOT_SET ->
                        throw new InvalidLedgerRequestException(Field.RECEIVER, send.getReceiverCase().name());
                };
        if (receiver instanceof Receiver.Customer) {
            VALIDATOR.require(send.getPayingBank().isEmpty(), Field.BANK);
        }
        if (currency == receiverCurrency) {
            VALIDATOR.require(!receiver.equals(new Receiver.Customer(sender)), Field.RECEIVER);
        }
        return new LedgerRequest.Send(
                id,
                new SentMoney(
                        sender,
                        toAmount(send.getSentAmount(), currency),
                        VALIDATOR.amountOrZero(Field.AMOUNT, send.getFee(), currency)),
                receiver,
                receiverCurrency);
    }
}
