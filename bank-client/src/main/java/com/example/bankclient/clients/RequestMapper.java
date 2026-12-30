package com.example.bankclient.clients;

import com.example.bank.generated.CancelRequest;
import com.example.bank.generated.Money;
import com.example.bank.generated.Receiver;
import com.example.bank.generated.RequestCancellationRequest;
import com.example.bank.generated.SendRequest;
import com.example.bank.generated.Sender;
import com.example.bankclient.models.payment.PaymentOrder;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

final class RequestMapper {

    private RequestMapper() {}

    static SendRequest toSend(PaymentOrder payment) {
        SendRequest.Builder request = SendRequest.newBuilder()
                .setPaymentId(payment.id())
                .setAmount(toMoney(payment.amount(), payment.currency()))
                .setSender(Sender.newBuilder()
                        .setAccountId(payment.sender().accountId())
                        .setName(payment.sender().name())
                        .setStreet(payment.sender().street())
                        .setPostcode(payment.sender().postcode())
                        .setTown(payment.sender().town())
                        .setCountry(payment.sender().country()))
                .setReceiver(Receiver.newBuilder()
                        .setName(payment.receiver().name())
                        .setBank(payment.receiver().bank())
                        .setAccountNumber(payment.receiver().accountNumber()));
        if (payment.message() != null) {
            request.setMessage(payment.message());
        }
        return request.build();
    }

    static CancelRequest toCancel(String paymentId, BigDecimal amount, Currency currency) {
        return CancelRequest.newBuilder()
                .setPaymentId(paymentId)
                .setAmount(toMoney(amount, currency))
                .build();
    }

    static RequestCancellationRequest toRequestCancellation(String paymentId, BigDecimal amount, Currency currency) {
        return RequestCancellationRequest.newBuilder()
                .setPaymentId(paymentId)
                .setAmount(toMoney(amount, currency))
                .build();
    }

    private static Money toMoney(BigDecimal amount, Currency currency) {
        return Money.newBuilder()
                .setValue(amount.toPlainString())
                .setCurrency(currency.name())
                .build();
    }
}
