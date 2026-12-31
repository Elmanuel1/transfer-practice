package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.BankRequest;
import com.example.bankproxy.clients.BankResponse;
import com.example.bankproxy.clients.ReferencedReply;
import com.example.bankproxy.clients.StatusRequestTranslator;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.StatusReply;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Asks the fictional bank for the status of a payment. */
@Component
@RequiredArgsConstructor
class StatusRequestMapper implements StatusRequestTranslator {

    private final FictionalBankMapper bank;

    @Override
    public BankRequest toRequest(PaymentId id) {
        return bank.toRequest("GET", "/payments/" + id.value(), null);
    }

    // Something between us and the bank can answer with 404 too. So the bank has to say it in the body.
    @Override
    public ReferencedReply<StatusReply> readReply(BankResponse response) {
        return bank.readReply(response, Set.of(200, 404), StatusBody::toStatusReply);
    }
}
