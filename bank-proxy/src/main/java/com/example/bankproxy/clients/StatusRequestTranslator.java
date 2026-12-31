package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.StatusReply;

/** Asks one bank for the status of a payment. */
public interface StatusRequestTranslator {

    BankRequest toRequest(PaymentId id);

    /** Gives "not found" only when the bank itself says so in its response. */
    ReferencedReply<StatusReply> readReply(BankResponse response);
}
