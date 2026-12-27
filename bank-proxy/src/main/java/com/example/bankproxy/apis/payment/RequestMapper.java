package com.example.bankproxy.apis.payment;

import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.ConfirmReturnRequest;
import com.example.bank.generated.FindRequest;
import com.example.bank.generated.Money;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.SendRequest;
import com.example.bankproxy.exception.InvalidPaymentException.Field;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.Receiver;
import com.example.bankproxy.models.payment.Sender;
import com.example.transfers.models.currency.Currency;
import java.util.List;
import org.jspecify.annotations.Nullable;

final class RequestMapper {

    // The same number is in bank.proto.
    private static final int MAX_IDS = 100;
    private static final int MAX_TEXT = 140;
    private static final int MAX_POSTCODE = 16;

    private RequestMapper() {}

    static PaymentOrder toOrder(SendRequest request) {
        com.example.bank.generated.Sender sender = request.getSender();
        com.example.bank.generated.Receiver receiver = request.getReceiver();
        return toOrder(
                request.getPaymentId(),
                request.getAmount(),
                new PaymentInstruction(
                        new Sender(
                                Require.id(Field.SENDER_ACCOUNT_ID, sender.getAccountId()),
                                Require.text(Field.SENDER_NAME, sender.getName(), MAX_TEXT),
                                Require.text(Field.SENDER_STREET, sender.getStreet(), MAX_TEXT),
                                Require.text(Field.SENDER_POSTCODE, sender.getPostcode(), MAX_POSTCODE),
                                Require.text(Field.SENDER_TOWN, sender.getTown(), MAX_TEXT),
                                Require.country(sender.getCountry())),
                        new Receiver(
                                Require.text(Field.RECEIVER_NAME, receiver.getName(), MAX_TEXT),
                                Require.bank(receiver.getBank()),
                                Require.accountNumber(receiver.getAccountNumber())),
                        request.getMessage().isEmpty() ? null : Require.message(request.getMessage(), MAX_TEXT)));
    }

    static PaymentOrder toOrder(CancelRequest request) {
        return toOrder(request.getPaymentId(), request.getAmount(), null);
    }

    static PaymentOrder toOrder(RequestCancellationRequest request) {
        return toOrder(request.getPaymentId(), request.getAmount(), null);
    }

    private static PaymentOrder toOrder(String id, Money amount, @Nullable PaymentInstruction instruction) {
        Currency currency = Require.currency(amount.getCurrency());
        return new PaymentOrder(
                new PaymentId(Require.id(Field.PAYMENT_ID, id)),
                Require.amount(amount.getValue(), currency),
                currency,
                instruction);
    }

    static PaymentId toId(ConfirmReturnRequest request) {
        return new PaymentId(Require.id(Field.PAYMENT_ID, request.getPaymentId()));
    }

    static List<PaymentId> toIds(FindRequest request) {
        Require.that(request.getPaymentIdsCount() <= MAX_IDS, Field.PAYMENT_IDS);
        return request.getPaymentIdsList().stream()
                .map(id -> new PaymentId(Require.id(Field.PAYMENT_ID, id)))
                .toList();
    }
}
