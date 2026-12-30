package com.example.bankproxy.apis.payment;

import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.ConfirmReturnRequest;
import com.example.bank.generated.FindRequest;
import com.example.bank.generated.Money;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.SendRequest;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.PersonalData;
import com.example.bankproxy.models.payment.Receiver;
import com.example.bankproxy.models.payment.Sender;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Maps requests that already keep the rules in bank.proto. */
final class RequestMapper {

    private RequestMapper() {}

    static PaymentOrder toOrder(SendRequest request) {
        com.example.bank.generated.Sender sender = request.getSender();
        com.example.bank.generated.Receiver receiver = request.getReceiver();
        return toOrder(
                request.getPaymentId(),
                request.getAmount(),
                new PaymentInstruction(
                        new Sender(
                                sender.getAccountId(),
                                new PersonalData(sender.getName()),
                                new PersonalData(sender.getStreet()),
                                new PersonalData(sender.getPostcode()),
                                new PersonalData(sender.getTown()),
                                sender.getCountry()),
                        new Receiver(
                                new PersonalData(receiver.getName()),
                                receiver.getBank(),
                                new PersonalData(receiver.getAccountNumber())),
                        request.getMessage().isEmpty()
                                ? null
                                : new PersonalData(request.getMessage())));
    }

    static PaymentOrder toOrder(CancelRequest request) {
        return toOrder(request.getPaymentId(), request.getAmount(), null);
    }

    static PaymentOrder toOrder(RequestCancellationRequest request) {
        return toOrder(request.getPaymentId(), request.getAmount(), null);
    }

    private static PaymentOrder toOrder(String id, Money amount, @Nullable PaymentInstruction instruction) {
        Currency currency = Currency.valueOf(amount.getCurrency());
        return new PaymentOrder(
                new PaymentId(id),
                currency.exact(new BigDecimal(amount.getValue())),
                currency,
                instruction);
    }

    static PaymentId toId(ConfirmReturnRequest request) {
        return new PaymentId(request.getPaymentId());
    }

    static List<PaymentId> toIds(FindRequest request) {
        return request.getPaymentIdsList().stream().map(PaymentId::new).toList();
    }
}
