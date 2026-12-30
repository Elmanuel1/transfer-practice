package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.BankRequest;
import com.example.bankproxy.clients.BankResponse;
import com.example.bankproxy.clients.CancellationTranslator;
import com.example.bankproxy.clients.ReferencedReply;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.PaymentOrder;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Asks the fictional bank to cancel a payment. */
@Component
@RequiredArgsConstructor
class CancellationMapper implements CancellationTranslator {

    private final FictionalBankMapper bank;

    record CancellationBody(String cancellationRequestId, String paymentId, String amount, String currency, String reasonCode) {}

    @Override
    public BankRequest toRequest(PaymentOrder order, CancellationMessage message) {
        CancellationBody body = new CancellationBody(
                message.id().value(),
                order.id().value(),
                order.amount().toPlainString(),
                order.currency().name(),
                message.reasonCode());
        return bank.toRequest("POST", "/cancellation-requests", body);
    }

    @Override
    public ReferencedReply<CancellationReply> readReply(BankResponse response) {
        return bank.readReply(response, Set.of(200), StatusBody::toCancellationReply);
    }
}
