package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.models.ledger.Payment;
import com.example.ledger.models.ledger.Receiver;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

final class PaymentMapper {

    private PaymentMapper() {}

    static Payment toPayment(com.example.ledger.generated.Payment payment) {
        String sender = Require.id(Field.SENDER_ACCOUNT_ID, payment.getSenderAccountId());
        Receiver receiver =
                switch (payment.getReceiverCase()) {
                    case RECEIVER_ACCOUNT_ID ->
                        new Receiver.Customer(Require.id(Field.RECEIVER, payment.getReceiverAccountId()));
                    case RECEIVER_BANK -> new Receiver.AtBank(Require.bank(payment.getReceiverBank()));
                    case RECEIVER_NOT_SET ->
                        throw new InvalidLedgerRequestException(Field.RECEIVER, payment.getReceiverCase().name());
                };
        Currency sentIn = Require.currency(payment.getSenderCurrency());
        Currency receivedIn = Require.currency(payment.getReceiverCurrency());
        BigDecimal sent = Require.amount(payment.getSentAmount(), sentIn);
        BigDecimal received = Require.amount(payment.getReceivedAmount(), receivedIn);
        if (sentIn == receivedIn) {
            Require.that(sent.equals(received), Field.AMOUNT, received);
            Require.that(!receiver.equals(new Receiver.Customer(sender)), Field.RECEIVER, sender);
        }
        return new Payment(
                sender, sent, Require.amountOrZero(payment.getFee(), sentIn), sentIn, receiver, received, receivedIn);
    }
}
