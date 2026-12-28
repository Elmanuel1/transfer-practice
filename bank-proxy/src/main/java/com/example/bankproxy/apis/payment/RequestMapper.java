package com.example.bankproxy.apis.payment;

import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.ConfirmReturnRequest;
import com.example.bank.generated.FindRequest;
import com.example.bank.generated.Money;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.SendRequest;
import com.example.bankproxy.exception.InvalidPaymentException;
import com.example.bankproxy.exception.InvalidPaymentException.Field;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.PersonalData;
import com.example.bankproxy.models.payment.Receiver;
import com.example.bankproxy.models.payment.Sender;
import com.example.transfers.apis.request.RequestValidator;
import com.example.transfers.models.currency.Currency;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

final class RequestMapper {

    // The same number is in bank.proto.
    private static final int MAX_IDS = 100;
    private static final int MAX_TEXT = 140;
    private static final int MAX_POSTCODE = 16;
    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");
    private static final Pattern BIC = Pattern.compile("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");

    private static final RequestValidator<Field> VALIDATOR = new RequestValidator<>(InvalidPaymentException::new);

    private RequestMapper() {}

    static PaymentOrder toOrder(SendRequest request) {
        com.example.bank.generated.Sender sender = request.getSender();
        com.example.bank.generated.Receiver receiver = request.getReceiver();
        return toOrder(
                request.getPaymentId(),
                request.getAmount(),
                new PaymentInstruction(
                        new Sender(
                                VALIDATOR.id(Field.SENDER_ACCOUNT_ID, sender.getAccountId()),
                                personal(Field.SENDER_NAME, sender.getName(), MAX_TEXT),
                                personal(Field.SENDER_STREET, sender.getStreet(), MAX_TEXT),
                                personal(Field.SENDER_POSTCODE, sender.getPostcode(), MAX_POSTCODE),
                                personal(Field.SENDER_TOWN, sender.getTown(), MAX_TEXT),
                                VALIDATOR.matching(Field.SENDER_COUNTRY, COUNTRY, sender.getCountry())),
                        new Receiver(
                                personal(Field.RECEIVER_NAME, receiver.getName(), MAX_TEXT),
                                VALIDATOR.matching(Field.RECEIVER_BANK, BIC, receiver.getBank()),
                                new PersonalData(VALIDATOR.accountNumber(Field.RECEIVER_ACCOUNT_NUMBER, receiver.getAccountNumber()))),
                        request.getMessage().isEmpty()
                                ? null
                                : new PersonalData(VALIDATOR.textOrBlank(Field.MESSAGE, request.getMessage(), MAX_TEXT))));
    }

    private static PersonalData personal(Field field, String value, int maxLength) {
        return new PersonalData(VALIDATOR.text(field, value, maxLength));
    }

    static PaymentOrder toOrder(CancelRequest request) {
        return toOrder(request.getPaymentId(), request.getAmount(), null);
    }

    static PaymentOrder toOrder(RequestCancellationRequest request) {
        return toOrder(request.getPaymentId(), request.getAmount(), null);
    }

    private static PaymentOrder toOrder(String id, Money amount, @Nullable PaymentInstruction instruction) {
        Currency currency = VALIDATOR.oneOf(Field.CURRENCY, Currency.values(), amount.getCurrency());
        return new PaymentOrder(
                new PaymentId(VALIDATOR.id(Field.PAYMENT_ID, id)),
                VALIDATOR.amount(Field.AMOUNT, amount.getValue(), currency),
                currency,
                instruction);
    }

    static PaymentId toId(ConfirmReturnRequest request) {
        return new PaymentId(VALIDATOR.id(Field.PAYMENT_ID, request.getPaymentId()));
    }

    static List<PaymentId> toIds(FindRequest request) {
        VALIDATOR.require(request.getPaymentIdsCount() <= MAX_IDS, Field.PAYMENT_IDS);
        return request.getPaymentIdsList().stream()
                .map(id -> new PaymentId(VALIDATOR.id(Field.PAYMENT_ID, id)))
                .toList();
    }
}
