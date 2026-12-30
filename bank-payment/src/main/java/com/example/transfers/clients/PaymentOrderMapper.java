package com.example.transfers.clients;

import com.example.bankclient.models.payment.PaymentOrder;
import com.example.bankclient.models.payment.Receiver;
import com.example.transfers.models.bankpayment.BankPayment;
import com.example.transfers.models.quote.Counterparty;
import com.example.transfers.models.transfer.WaitingForBank;
import java.util.Objects;

/** Says for a transfer what its bank has to pay. */
public final class PaymentOrderMapper {

    private PaymentOrderMapper() {}

    public static PaymentOrder toOrder(BankPayment payment) {
        WaitingForBank transfer = payment.transfer();
        Counterparty.Outside receiver = (Counterparty.Outside) transfer.order().counterparty();
        return new PaymentOrder(
                transfer.id(),
                transfer.price().receivedAmount(),
                transfer.price().receivedCurrency(),
                payment.sender(),
                new Receiver(
                        receiver.name(),
                        Objects.requireNonNull(receiver.bank()),
                        Objects.requireNonNull(receiver.accountNumber())),
                transfer.order().message());
    }
}
