package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.BankRequest;
import com.example.bankproxy.clients.BankResponse;
import com.example.bankproxy.clients.CreditTransferTranslator;
import com.example.bankproxy.clients.ReferencedReply;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.PersonalData;
import com.example.bankproxy.models.payment.Receiver;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.Sender;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sends a payment to the fictional bank as JSON. */
@Component
@RequiredArgsConstructor
class CreditTransferMapper implements CreditTransferTranslator {

    private final FictionalBankMapper bank;

    record PaymentBody(
            String paymentId,
            String amount,
            String currency,
            SenderBody sender,
            ReceiverBody receiver,
            @Nullable String message) {}

    record SenderBody(String name, String street, String postcode, String town, String country) {}

    record ReceiverBody(String name, String bank, String accountNumber) {}

    @Override
    public BankRequest toRequest(PaymentOrder order, PaymentInstruction instruction) {
        Sender sender = instruction.sender();
        Receiver receiver = instruction.receiver();
        PersonalData message = instruction.message();
        PaymentBody body = new PaymentBody(
                order.id().value(),
                order.amount().toPlainString(),
                order.currency().name(),
                new SenderBody(
                        sender.name().value(),
                        sender.street().value(),
                        sender.postcode().value(),
                        sender.town().value(),
                        sender.country()),
                new ReceiverBody(
                        receiver.name().value(), receiver.bank(), receiver.accountNumber().value()),
                message == null ? null : message.value());
        return bank.toRequest("POST", "/payments", body);
    }

    @Override
    public ReferencedReply<SendReply> readReply(BankResponse response) {
        return bank.readReply(response, Set.of(200), StatusBody::toSendReply);
    }
}
